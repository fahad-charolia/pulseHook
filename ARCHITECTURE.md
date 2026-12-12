# Architecture

How PulseHook works, why it is built this way, and what it costs. For setup and API usage see the
[README](README.md); the API itself is described in [`openapi.yaml`](openapi.yaml).

- [The problem](#the-problem)
- [The big picture](#the-big-picture)
- [Life of an event](#life-of-an-event)
- [Event states](#event-states)
- [Design decisions and trade-offs](#design-decisions-and-trade-offs)
- [Delivery guarantees](#delivery-guarantees)
- [What happens when something fails](#what-happens-when-something-fails)
- [Running more than one instance](#running-more-than-one-instance)
- [Data and where it lives](#data-and-where-it-lives)
- [Security model](#security-model)
- [Observability](#observability)
- [Performance and limits](#performance-and-limits)
- [Known gaps](#known-gaps)
- [Where to look in the code](#where-to-look-in-the-code)

## The problem

A webhook is an HTTP callback: when something happens in your system, you `POST` to a URL your customer owns. Sending
one is trivial. Sending millions for many customers is not, because the receivers are other people's servers: slow,
down, misconfigured, rate-limited, or hostile. A naive "loop and POST" loses events when you crash, hammers a
recovering server, lets one bad customer stall everyone, and can be turned against your own network.

PulseHook is the delivery layer that handles this. The sender hands it an event once; PulseHook makes sure every
subscribed endpoint receives it, signed, with retries and isolation between tenants.

Goals: reliable at-least-once delivery, tenant isolation, horizontal scaling without per-instance configuration,
safe defaults, and behaviour under failure that is documented and tested rather than accidental.

Non-goals: exactly-once delivery (not achievable over HTTP), ordering guarantees, a UI, payload transformation.

## The big picture

```mermaid
flowchart LR
    app([Your application]) -->|"POST /events"| api["API<br/>auth · rate limit · idempotency"]
    api -->|"event + outbox row<br/>(one transaction)"| pg[("PostgreSQL<br/>system of record")]
    pg -->|"outbox rows"| relay["Outbox relay"]
    relay -->|publish| kafka[["Kafka<br/>webhook-events"]]
    kafka --> worker["Delivery workers"]
    worker -->|"signed POST"| cust([Customer endpoints])
    worker -->|"attempts and status"| pg
    worker -.->|"dead letters"| dlq[["Kafka<br/>webhook-events.DLQ"]]
    jobs["Retry and recovery jobs"] -->|"due retries:<br/>new outbox rows"| pg
    api <-->|"rate limit,<br/>idempotency"| redis[("Redis<br/>shared fast state")]
    worker <-->|"circuit breaker<br/>state"| redis
```

Three stores, three jobs:

| Store | Role | Lost if it disappears? |
|---|---|---|
| **PostgreSQL** | The truth: events, delivery attempts, retry schedule, the outbox. | Yes. This is the one that must be backed up. |
| **Kafka** | Work queue. Spreads delivery work over consumers and absorbs bursts. | No. Events survive in PostgreSQL and are republished. |
| **Redis** | Speed and coordination: rate limits, idempotency fast path, circuit state, node-id leases. | No. Every use has a defined fallback (see failure table). |

## Life of an event

```mermaid
sequenceDiagram
    autonumber
    participant C as Your application
    participant A as API
    participant R as Redis
    participant P as PostgreSQL
    participant L as Outbox relay
    participant K as Kafka
    participant W as Delivery worker
    participant E as Customer endpoint

    C->>A: POST /events (API key, idempotencyKey)
    A->>R: rate limit check, SET NX idempotency key
    A->>P: one transaction: event (PENDING) + outbox row
    A-->>C: 202 Accepted, event_id
    Note over L,P: woken right after commit,<br/>plus a 500 ms safety-net poll
    L->>P: lock outbox rows (FOR UPDATE SKIP LOCKED)
    L->>K: publish and wait for the broker's ack
    L->>P: delete the rows that were acknowledged
    K->>W: message
    W->>P: plan: which endpoints, already delivered?
    W->>E: signed POST (no DB transaction open)
    E-->>W: 2xx
    W->>P: record attempts and final status (one short transaction)
    W->>K: acknowledge the offset
```

1. **Ingest.** The API authenticates the tenant (API key), applies the rate limit, claims the idempotency key in Redis,
   validates the payload (1 MiB cap) and stores the event as `PENDING`.
2. **Outbox.** In the *same transaction* it inserts a message into the `outbox_messages` table. The event and its
   "send this to Kafka" instruction commit together or not at all. This closes the classic dual-write gap: there is no
   moment where the database says "accepted" but Kafka never hears about it.
3. **Relay.** `OutboxRelay` reads rows with `FOR UPDATE SKIP LOCKED` (so several instances never take the same row),
   publishes them, waits for the broker acknowledgement, then deletes them. A crash in between means the row is sent
   again, which is why the system is at-least-once.
4. **Deliver.** A worker consumes the message and works in three phases, so that **no database connection is held while
   waiting for a customer's server**:
   - *Plan:* look up the target endpoints; skip any that already have a `SUCCESS` attempt for this event.
   - *Deliver:* one HTTP call per endpoint, guarded by that endpoint's circuit breaker. Redirects are never followed.
   - *Record:* in one short transaction, write the attempt rows, schedule retries or dead-letter messages, and set the
     event's final status.
5. **Acknowledge.** The Kafka offset is acknowledged in a `finally` block, always. Retrying is not Kafka's job; it is
   driven by the database (below).

### Retries are driven by the database

A failed attempt stores `next_retry_at` in `delivery_attempts` (exponential, linear or fixed backoff; exponential
multiplies the base delay by 5 per attempt, capped at 3 h; full jitter is applied except for fixed). A scheduled job
finds due rows, sets the event back to `PENDING`, and inserts a new outbox row. That reuses the exact same path as a
first delivery.

Why not Kafka retry topics? A timestamp column is a perfect, queryable, restart-proof timer; delays of minutes to hours
are awkward in a log; and the retry state is visible to operators with plain SQL.

### The safety net

`StuckEventDetector` looks for events that are still `PENDING`, have made no progress and have no outbox row waiting
(for example a worker died after the HTTP call but before recording). A recovery job republishes them, with a
`RecoveryCooldown` so an event is not republished over and over. `recovery.stuck-after` (5 minutes) must exceed your
worst-case consumer lag, or healthy backlog gets "recovered" as duplicates.

## Event states

```mermaid
stateDiagram-v2
    direction LR
    [*] --> PENDING: accepted
    PENDING --> DELIVERED: all endpoints 2xx
    PENDING --> FAILED: retry scheduled
    PENDING --> DEAD_LETTERED: gave up
    FAILED --> PENDING: retry due or manual retry
    DEAD_LETTERED --> PENDING: manual retry
    DELIVERED --> [*]
```

With several endpoints, the event's status is the "worst" of its parts: any endpoint still waiting for a retry keeps
the event `FAILED`; otherwise any dead-lettered endpoint makes it `DEAD_LETTERED`; only when all succeeded is it
`DELIVERED`. Endpoints that already succeeded are never called again on a retry.

What counts as a failure:

| Response | Treated as | Result |
|---|---|---|
| 2xx | Success | Recorded, done |
| 5xx, timeout, connection error | Transient | Retry with backoff, up to `max_attempts` (default 5, max 10) |
| 408, 425, 429 | Transient ("try again later") | Retry |
| Other 4xx, DNS or TLS errors | Permanent | Dead-letter queue, no retry |
| Circuit open | Fast-fail, no HTTP call | Retry scheduled; an open circuit alone never dead-letters an event |

## Design decisions and trade-offs

| Decision | Why | What it costs |
|---|---|---|
| **Transactional outbox** instead of publishing to Kafka in the request | Atomic with the business write; survives a Kafka outage; no new infrastructure | An extra table and relay; duplicates are possible (at-least-once); up to ~500 ms extra latency if the wake-up is missed |
| **PostgreSQL as the system of record**, Kafka as a queue | Transactions, constraints, queries and history; Kafka only moves work | Two systems to keep in step (the outbox's job) |
| **DB-driven retries** | Durable, queryable timers; one code path for first and later attempts | A scheduler job and a recovery job to run and reason about |
| **Always acknowledge the Kafka offset** | A poison message must not block a partition; retry state lives in the database anyway | A crash before the ack redelivers the message; the success guard absorbs it |
| **Three-phase delivery** (no DB connection during HTTP) | A slow customer cannot exhaust the connection pool | A crash between "HTTP done" and "recorded" re-sends once (see guarantees) |
| **Idempotency in two layers**: Redis `SET NX` (24 h) plus a `UNIQUE(tenant, idempotency_key)` database constraint | Redis is the fast path; the constraint is the durable backstop and works when Redis is down | Two mechanisms to keep consistent; the key is released if the transaction rolls back |
| **Circuit breaker per endpoint** (Resilience4j), state shared through Redis | One dead endpoint stops consuming worker threads; others are unaffected | Each instance keeps its own sliding window; only the *state* is shared |
| **`TENANT_SPREAD` partition keys** (default) | A busy tenant uses up to 4 partitions instead of monopolising one | No per-tenant ordering; `TENANT` gives strict order if you need it |
| **Advisory locks** for scheduled jobs | Reuses the shared database; non-blocking; released automatically on crash | Ties job coordination to PostgreSQL |
| **Redis leases for Snowflake node ids** | No per-instance numbering; a crashed instance frees its id | Needs Redis at boot (falls back to a host-name based id) |
| **Fail-open when Redis is down** (configurable) | Availability beats strictness for rate limits and cooldowns; the database stays authoritative | Briefly over-admitting traffic; possible duplicate recovery republishes |
| **Plain blocking HTTP client** | Simple, easy to reason about; timeouts (5 s connect, 10 s read) bound the cost | Slow receivers hold a listener thread; throughput is bounded by consumer threads |

## Delivery guarantees

- **At-least-once.** An accepted event is delivered at least once to every active subscribed endpoint, as long as the
  database survives.
- **Not exactly-once.** Over HTTP it cannot be. The unavoidable window: a worker gets a `2xx` from the customer and
  crashes before recording it. The event stays `PENDING`, the recovery job republishes it, and the customer sees it a
  second time. Receivers should de-duplicate on the `X-PulseHook-Event-Id` header.
- **Duplicates are otherwise absorbed:** a `SUCCESS` attempt row per (event, endpoint) stops a redelivered Kafka
  message from calling an endpoint that already succeeded.
- **No ordering.** Retries with backoff reorder events anyway, so none is promised.
- **Ingest is idempotent.** The same `idempotencyKey` returns the original `event_id` (`200`, `"duplicate": true`).
  The Redis key lives 24 h; the database constraint lives as long as the event row does.

## What happens when something fails

| What fails | Behaviour | Why it is safe |
|---|---|---|
| **A customer endpoint** is down or slow | Retries with backoff and jitter; after repeated failures its circuit opens and calls fast-fail | Other endpoints and tenants keep flowing |
| **Kafka is down** | Ingest still answers `202`; events and outbox rows pile up in PostgreSQL; the relay drains them when Kafka returns | The outbox is the buffer. `pulsehook_outbox_oldest_age_seconds` shows the backlog |
| **Redis is down** | Rate limiting fails open (configurable); idempotency falls back to the database constraint; circuit state stops syncing; recovery cooldown fails open | Redis only speeds things up; PostgreSQL is authoritative |
| **PostgreSQL is down** | API answers `503` within about 5 s (Hikari timeout); readiness goes `DOWN`; nothing is accepted that cannot be stored | Refusing is safer than accepting and losing |
| **An instance crashes mid-delivery** | Kafka redelivers or the recovery job republishes; the success guard prevents repeat calls to endpoints already recorded as delivered | At-least-once, with the one window described above |
| **An instance crashes between commit and relay** | The outbox row is still in PostgreSQL; any instance's relay sends it | That is the point of the outbox |
| **A message cannot be deserialised** | The relay drops that outbox row (logged); the recovery job later republishes the event if it is still stuck | One bad row cannot block the queue |

Much of this is covered by integration tests (Testcontainers: outbox, retries, rate limiting, circuit breaker, health
probes). The outage behaviours (Redis down, PostgreSQL down, Kafka down) were also checked by hand against the real
stack.

## Running more than one instance

Instances are identical and need no per-instance settings.

- **Kafka** spreads partitions over the consumer group. Parallel consumers across *all* instances are capped by the
  partition count (default 6): to use more than `partitions` threads, raise it.
- **Scheduled jobs** (retry scheduler, recovery job) take a PostgreSQL advisory lock per tick
  (`pg_try_advisory_xact_lock`, keys 7001 and 7002), so only one instance runs each at a time. The lock disappears with
  the transaction, so a crashed instance cannot hold it forever.
- **Ids**: ids are Snowflake ids (1 sign bit, 41 bits of time, 10 bits of node, 12 bits of sequence). Each instance
  leases a unique node id from Redis (`SET NX` with a TTL, renewed in the background) or you can pin one with
  `SNOWFLAKE_NODE_ID`.
- **Circuit breakers**: state changes are written to Redis and every instance re-reads them at most every 5 s, so a
  failing endpoint is isolated cluster-wide, not once per instance.
- **Auth cache**: API-key verification (bcrypt) is cached for 60 s per instance, so a rotated key can stay valid on
  other instances for up to that long.

## Data and where it lives

**PostgreSQL** (schema is managed only by Liquibase; Hibernate validates but never changes it):

| Table | Holds |
|---|---|
| `tenants` | Tenant, tier (rate limit), bcrypt hash and prefix of the API key |
| `webhook_endpoints` | Per tenant: URL, subscribed event types, signing secret, retry policy, active flag |
| `webhook_events` | One row per accepted event: payload, status, idempotency key (`UNIQUE` per tenant) |
| `delivery_attempts` | One row per attempt: endpoint, HTTP status, response time, `next_retry_at` |
| `outbox_messages` | Messages waiting to be sent to Kafka; rows exist only until the broker acknowledges |

**Kafka topics:** `webhook-events` (work) and `webhook-events.DLQ` (dead letters).

**Redis keys** (all with TTLs): `idempotency:` (24 h), `ratelimit:` (counters per minute window),
`circuit:` (breaker state), `recovery:` (cooldown), `pulsehook:node-id:` (leases).

Ids look like `evt_<snowflake>`, `ep_<snowflake>`, `tn_<snowflake>`; they sort roughly by creation time.

## Security model

- **Tenant auth:** `Authorization: Bearer pk_<live|test>_<prefix>_<secret>`. Only a bcrypt hash is stored. The prefix is
  used to look the tenant up, so the slow hash runs against one candidate. Admin routes use a separate
  `X-Admin-Token`, compared in constant time.
- **Signed deliveries:** each request carries `X-PulseHook-Signature: t=<unix seconds>,v1=<hex>`, where `v1` is
  HMAC-SHA256 of `"<timestamp>.<raw body>"` with the endpoint's signing secret. Receivers recompute it, compare in
  constant time and reject timestamps older than a few minutes (replay protection). Other headers:
  `X-PulseHook-Event-Id`, `X-PulseHook-Event-Type`, `X-PulseHook-Timestamp`.
- **SSRF protection:** customer URLs are validated at registration **and again at delivery time**. Private, loopback and
  link-local targets are blocked by default, and redirects are never followed. A small time-of-check window remains
  (DNS can change between check and connect); pair this with network egress rules in sensitive deployments.
- **Isolation:** tenant data is always looked up by tenant id, and rate limits and breakers are per tenant and per
  endpoint.
- Details and known gaps: [SECURITY.md](SECURITY.md).

## Observability

- **Health:** `/actuator/health/liveness` (process alive, no dependency checks) and `/actuator/health/readiness`
  (database, Redis, Kafka topics).
- **Metrics:** `/actuator/prometheus`: delivery attempts and latency, circuit fast-fails, pending events per tenant,
  and the outbox gauges `pulsehook_outbox_size`, `pulsehook_outbox_oldest_age_seconds`, `pulsehook_outbox_failing`.
- **Alerts:** starting rules in `docker/prometheus-alerts.yml` (outbox backlog growing, failing publishes, pending
  events, instance down).
- **History:** every attempt is stored and readable through the API (`GET /events/{id}/attempts`).

## Performance and limits

One measured run (single laptop, everything on one machine, Docker limited to 10 vCPUs, one instance, 6 partitions,
a trivial local receiver): the API accepted **1,200 events/s with a p95 of 6 ms and no errors**, so its ceiling was not
reached. End-to-end delivery sustained roughly **350 events/s**; above that, events queue and drain afterwards, with
zero lost or duplicated events in every run. The limiting factor (three listener threads or the test receiver) has not
been identified yet. These numbers describe one machine and one short test, not a production deployment.

Structural limits to keep in mind: parallel deliveries are bounded by Kafka partitions times listener concurrency;
a slow receiver occupies a listener thread for up to the 10 s read timeout; and `webhook_events` and
`delivery_attempts` grow without bound until a retention job exists.

## Known gaps

Deliberately not built yet; see also "Known limitations" in the README.

- Data retention and archiving.
- Encryption of signing secrets at rest.
- Overlapping API keys (a rotated key stops working immediately on the instance that rotated it).
- Circuit-breaker behaviour under flapping endpoints across many instances is untested.
- No UI, no payload transformation, no per-tenant ordering.

## Where to look in the code

Package-by-feature under `com.github.fahad_charolia.pulseHook`:

| Concern | Start here |
|---|---|
| Ingest | `event/EventController`, `event/service/EventService`, `event/service/IdempotencyService` |
| Outbox | `outbox/OutboxRelay`, `outbox/OutboxRepository`, `messaging/EventPublisher` |
| Delivery | `delivery/worker/DeliveryWorker`, `delivery/service/DeliveryProcessor`, `delivery/service/WebhookDeliveryService` |
| Retries and recovery | `retry/worker/RetryScheduler`, `retry/service/BackoffCalculator`, `delivery/worker/StuckEventDetector` |
| Circuit breaker | `circuitbreaker/CircuitBreakerManager`, `circuitbreaker/CircuitBreakerStateStore` |
| Rate limiting | `ratelimit/RateLimitService` |
| Security | `security/TenantAuthenticator`, `security/ssrf/EndpointUrlValidator`, `delivery/service/HmacSigningService` |
| Multi-instance | `common/lock/DbAdvisoryLock`, `common/util/NodeIdAllocator`, `common/util/SnowflakeIdGenerator` |
| Settings | `config/PulseHookProperties` (every `pulsehook.*` setting, defaults in `application.yaml`) |
| Schema | `liquibase/changelog/` |
