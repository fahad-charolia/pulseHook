# PulseHook

[![CI](https://github.com/fahad-charolia/pulseHook/actions/workflows/ci.yml/badge.svg)](https://github.com/fahad-charolia/pulseHook/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

A multi-tenant webhook delivery engine. Your application sends PulseHook an event once; PulseHook delivers it to
every webhook URL your customers registered, signs each request, retries failures with backoff, and gives you a
dead-letter queue, circuit breakers and metrics, so a slow or broken customer endpoint never hurts anyone else.

Java 21 · Spring Boot 4 · PostgreSQL · Kafka · Redis · Liquibase · Resilience4j

Run it yourself with Docker Compose, or host it as a service for other teams. One instance works out of the box;
more instances need no extra configuration.

---

## Contents
- [How it works](#how-it-works) (and [ARCHITECTURE.md](ARCHITECTURE.md))
- [Quick start](#quick-start)
- [Using the API](#using-the-api)
- [Verifying signatures (for receivers)](#verifying-signatures-for-receivers)
- [Delivery guarantees](#delivery-guarantees)
- [Configuration](#configuration)
- [Running more than one instance](#running-more-than-one-instance)
- [Operations: health, metrics, alerts](#operations-health-metrics-alerts)
- [Performance](#performance)
- [Known limitations](#known-limitations)
- [Development](#development)
- [Contributing, security and license](#contributing-security-and-license)

---

## How it works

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

1. **Ingest.** The API authenticates the tenant (API key), applies the rate limit, de-duplicates by idempotency key,
   and stores the event. The message for Kafka is written to an outbox table in the *same* transaction, so an
   accepted event can never be lost between the database and Kafka.
2. **Relay.** A background relay publishes outbox rows to Kafka and deletes them once the broker acknowledges.
3. **Deliver.** Workers consume from Kafka, sign the payload (HMAC-SHA256) and POST it to every matching endpoint.
   No database transaction is held during the HTTP call.
4. **Retry.** Failed deliveries get a retry time (exponential, linear or fixed backoff with jitter). Permanent
   failures (4xx other than 408/425/429) and exhausted retries go to the dead-letter queue.
5. **Protect.** Each endpoint has a circuit breaker (state shared across instances), and customer URLs are checked
   against SSRF (private and loopback addresses are blocked by default; redirects are never followed).

An event moves through these states:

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

For the reasoning behind these choices, the failure behaviour and the trade-offs, read [ARCHITECTURE.md](ARCHITECTURE.md).

### See it work

A real run against a local stack (keys shortened). The same requests are explained step by step in
[Using the API](#using-the-api).

```text
# 1. create a tenant (admin)
201 {"tenant_id": "tn_59616195366215680", "name": "acme", "tier": "PRO", "api_key": "pk_live_UPJjn1w3m..."}

# 2. register an endpoint
201 {"endpoint_id": "ep_59616196158939136", "url": "http://host.docker.internal:9000/ok",
     "event_types": ["payment.succeeded"], "signing_secret": "whsec_geBIP..."}

# 3. send an event
202 {"event_id": "evt_59616196360265728", "status": "PENDING"}

# 4. send it again with the same idempotencyKey: not delivered twice
200 {"event_id": "evt_59616196360265728", "status": "PENDING", "duplicate": true}

# 5. a moment later
200 {"event_id": "evt_59616196360265728", "event_type": "payment.succeeded", "status": "DELIVERED", "total_attempts": 1}

# 6. delivery history
200 [{"attempt_number": 1, "status": "SUCCESS", "http_status_code": 200, "response_time_ms": 121}]

# the receiver saw exactly one request
{"total": 1, "unique": 1, "duplicates": 0}
```

---

## Quick start

You need Docker with Compose.

```bash
git clone <this repo> && cd PulseHook/docker
cp .env.example .env            # then edit .env: set PULSEHOOK_ADMIN_TOKEN and the database password
docker compose -f docker-compose.yaml -f docker-compose.infra.yaml up -d --build
curl localhost:8080/actuator/health/readiness        # {"status":"UP", ...}
```

This starts PostgreSQL, Redis, Kafka, a one-shot `migrate` container (applies the schema, then exits) and the app
on port **8080**. To use your own PostgreSQL, Redis and Kafka, leave out `docker-compose.infra.yaml` and point the
`SPRING_*` variables in `.env` at them.

Optional layers: `-f docker-compose.monitoring.yaml` adds Prometheus (9090) and Grafana (3000);
`-f docker-compose.scale.yaml` puts an nginx load balancer in front of several replicas.

Stop and delete everything, including data: `docker compose -f docker-compose.yaml -f docker-compose.infra.yaml down -v`.

---

## Using the API

All routes are under `/api/v1`. Tenants authenticate with `Authorization: Bearer <api key>`; the admin routes use
`X-Admin-Token: <PULSEHOOK_ADMIN_TOKEN>`.

**1. Create a tenant** (admin). The API key is shown **once**.
```bash
curl -s -X POST localhost:8080/api/v1/internal/admin/tenants \
  -H "X-Admin-Token: $PULSEHOOK_ADMIN_TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"acme","tier":"PRO","environment":"live"}'
# -> {"tenant_id":"tn_...","api_key":"pk_live_..._...", ...}
```
Tiers: `FREE`, `PRO`, `ENTERPRISE` (they set the rate limit). Rotate a key with
`POST /internal/admin/tenants/{tenantId}/api-key/rotate`; the old key stops working immediately.

**2. Register a webhook endpoint.** The signing secret is returned **once**.
```bash
curl -s -X POST localhost:8080/api/v1/endpoints -H "Authorization: Bearer $API_KEY" -H 'Content-Type: application/json' \
  -d '{"url":"https://example.com/hooks","eventTypes":["payment.succeeded"],
       "retryPolicy":{"max_attempts":5,"backoff":"EXPONENTIAL"}}'
# -> {"endpoint_id":"ep_...","signing_secret":"whsec_..."}
```
`backoff` is `EXPONENTIAL`, `LINEAR` or `FIXED`; `max_attempts` is 1 to 10.

**3. Send an event.**
```bash
curl -s -X POST localhost:8080/api/v1/events -H "Authorization: Bearer $API_KEY" -H 'Content-Type: application/json' \
  -d '{"eventType":"payment.succeeded","payload":{"amount":1000},"idempotencyKey":"order-1234"}'
# -> 202 {"event_id":"evt_...","status":"PENDING"}
```
Sending the same `idempotencyKey` again returns `200` with the original `event_id` and `"duplicate":true`; the event
is not delivered twice. Keys are remembered per tenant.

The full, machine-readable description is the OpenAPI spec: [`openapi.yaml`](openapi.yaml). A running instance
serves it at `/v3/api-docs` and an interactive page (try requests from the browser) at `/swagger-ui.html`; both are
public and describe the API only. To switch them off on an internet-facing deployment, set
`SPRINGDOC_API_DOCS_ENABLED=false` and `SPRINGDOC_SWAGGER_UI_ENABLED=false`.

| Route | Purpose |
|---|---|
| `POST /events` | publish an event (202 new, 200 duplicate, 429 rate limited) |
| `GET /events/{id}` and `GET /events/{id}/attempts` | status and the full delivery history |
| `POST /events/{id}/retry` | replay failed deliveries now |
| `POST /endpoints`, `GET /endpoints`, `DELETE /endpoints/{id}` | manage endpoints |
| `GET /endpoints/{id}/circuit`, `POST /endpoints/{id}/circuit/reset` | inspect or reset the circuit breaker |
| `GET /dlq` | list dead-lettered events |

Errors are JSON `{"error": "...", "message": "..."}`: 400 bad input, 401 bad key, 404, 429 (with `Retry-After`),
503 when the database is temporarily unreachable.

> **Local testing:** your receiver on `localhost` or a private IP is blocked by the SSRF check. For development only,
> set `PULSEHOOK_SSRF_ALLOW_PRIVATE_NETWORKS=true` (see `docker/pulsehook.env.example`).

---

## Verifying signatures (for receivers)

Every delivery is a `POST` with the event payload as JSON and these headers:

| Header | Meaning |
|---|---|
| `X-PulseHook-Event-Id` | unique event id. **Use it to de-duplicate.** |
| `X-PulseHook-Event-Type` | the event type |
| `X-PulseHook-Timestamp` | unix seconds when the request was signed |
| `X-PulseHook-Signature` | `t=<timestamp>,v1=<hex HMAC-SHA256>` |

To verify: take the raw request body, build `"<timestamp>.<body>"`, compute HMAC-SHA256 with the endpoint's signing
secret (the part after `whsec_` is URL-safe base64 of the key), compare to `v1` in constant time, and reject
timestamps older than about 5 minutes to stop replays. Respond with any 2xx quickly; anything else is retried.

---

## Delivery guarantees

- **At-least-once.** Once the API answers `202`, the event is stored and will be delivered, even if the process
  crashes or Kafka is down for a while. In rare cases (a crash right after your endpoint answered, before the result
  was recorded) the same event is delivered again. **Receivers must de-duplicate on `X-PulseHook-Event-Id`.**
- **Ordering.** By default (`TENANT_SPREAD`) one tenant's events are spread over a few partitions so a busy tenant is
  not limited to one consumer thread; order across partitions is not guaranteed. If you need strict per-tenant order,
  set `PULSEHOOK_KAFKA_PARTITION_KEY=TENANT` (one consumer thread per tenant).
- **Isolation.** A slow or failing endpoint trips its own circuit breaker; other endpoints and tenants keep flowing.
- **Known limits.** A tenant's rotated API key may still work on other instances for up to
  `PULSEHOOK_AUTH_CACHE_TTL` (60 s; set `0s` for instant revocation). A DNS-rebinding window exists between the SSRF
  check and the connection; add an egress firewall if you host for strangers.

---

## Configuration

Every setting has a safe default and can be set in `application.yaml` or as an environment variable
(`pulsehook.kafka.partitions` becomes `PULSEHOOK_KAFKA_PARTITIONS`). Durations accept `500ms`, `30s`, `5m`, `2h`.

| Variable | Default | What it does |
|---|---|---|
| `PULSEHOOK_ADMIN_TOKEN` | required | token for the admin routes |
| `SPRING_DATASOURCE_URL` / `_USERNAME` / `_PASSWORD` | compose defaults | PostgreSQL |
| `SPRING_REDIS_HOST` / `_PORT` / `_PASSWORD` | `redis` / 6379 | Redis |
| `SPRING_KAFKA_BOOTSTRAP_SERVERS` | `kafka:29092` | Kafka (any `spring.kafka.*` property works) |
| `PULSEHOOK_KAFKA_PARTITIONS` | 6 | partitions = maximum parallel consumers across all instances |
| `PULSEHOOK_KAFKA_PARTITION_KEY` | `TENANT_SPREAD` | `TENANT`, `TENANT_SPREAD` or `EVENT` |
| `PULSEHOOK_KAFKA_SPREAD_BUCKETS` | 4 | partitions one tenant can use in `TENANT_SPREAD` |
| `PULSEHOOK_KAFKA_CREATE_TOPICS` | true | set false if the cluster owner manages topics |
| `PULSEHOOK_DELIVERY_CONNECT_TIMEOUT` / `_READ_TIMEOUT` | 5s / 10s | timeouts calling customer endpoints |
| `PULSEHOOK_RETRY_BASE_DELAY_MS` / `_MAX_DELAY` | 60000 / 3h | backoff base and cap |
| `PULSEHOOK_RATELIMIT_FREE_PER_MINUTE` / `_PRO_` / `_ENTERPRISE_` | 100 / 10000 / unlimited | events per minute per tier (0 = unlimited) |
| `PULSEHOOK_RATELIMIT_FAIL_OPEN` | true | Redis down: true accepts requests, false answers 503 |
| `PULSEHOOK_SSRF_ENABLED` / `_ALLOW_PRIVATE_NETWORKS` / `_REQUIRE_HTTPS` | true / false / false | protection for customer URLs |
| `PULSEHOOK_AUTH_CACHE_TTL` | 60s | API-key verification cache (`0s` disables) |
| `PULSEHOOK_SCHEDULING_ENABLED` | true | false on API-only instances |
| `PULSEHOOK_OUTBOX_POLL_INTERVAL` | 500ms | safety-net poll of the outbox (a commit also wakes it at once) |

Settings are validated at startup, so a typo fails fast with a clear message.

---

## Running more than one instance

Start more replicas, for example `docker compose ... -f docker-compose.scale.yaml up -d --scale pulsehook=3`.
There is nothing else to configure:

- **IDs.** Each instance claims a unique Snowflake node id from Redis (a lease that expires if the instance dies).
  To pin ids yourself, set `SNOWFLAKE_NODE_ID` per instance (0 to 1023).
- **Jobs.** The retry and recovery jobs take a PostgreSQL advisory lock, so only one instance runs each tick.
- **Work.** Kafka spreads partitions over the consumers. Keep `PULSEHOOK_KAFKA_PARTITIONS` at least as large as the
  total number of consumer threads you want (instances × `spring.kafka.listener.concurrency`, default 3).
- **Rolling updates.** `SIGTERM` finishes in-flight requests (graceful shutdown, 30 s). Use
  `/actuator/health/liveness` for liveness and `/actuator/health/readiness` for readiness probes.

---

## Operations: health, metrics, alerts

- **Health:** `/actuator/health/liveness` (process alive, no dependency checks) and `/actuator/health/readiness`
  (database, Redis, Kafka topics). Readiness answers 503 within about 5 s when the database is down.
- **Metrics:** `/actuator/prometheus`. Useful ones: `pulsehook_delivery_attempts_total`, `pulsehook_delivery_latency_seconds`,
  `pulsehook_circuit_fastfails_total`, `pulsehook_queue_pending` (per tenant), and the outbox gauges
  `pulsehook_outbox_size`, `pulsehook_outbox_oldest_age_seconds`, `pulsehook_outbox_failing`.
- **Alerts:** `docker/prometheus-alerts.yml` has starting rules (outbox backlog, failing publishes, pending events,
  instance down), loaded automatically by the monitoring compose file.
- **Reading the outbox:** healthy is about 0 rows. A growing size with a growing age means events are accepted but
  not leaving, usually because Kafka is unreachable. Nothing is lost; the backlog drains when Kafka returns.

---

## Performance

One measured run, so treat it as a guide and not a promise. Conditions: a single laptop (16 threads) running everything
(PulseHook, PostgreSQL, Kafka, Redis, the load generator and the receiver), Docker limited to 10 vCPUs, one PulseHook
instance, 6 Kafka partitions (3 listener threads), a local Python receiver answering `200`, k6 sending at a fixed rate
for 2 minutes per step with one endpoint per tenant.

| Sent | Accepted | API p95 | Delivered | Duplicates |
|---|---|---|---|---|
| 400 events/s | 48,001 | 3 ms | 48,001 | 0 |
| 800 events/s | 96,001 | 4 ms | 96,001 | 0 |
| 1,200 events/s | 144,001 | 6 ms | 144,001 | 0 |

- Ingest accepted every step with no errors, so the ingest ceiling was **not** reached; it is at least 1,200 events/s on
  that hardware.
- End-to-end delivery sustained roughly **350 events/s**. Above that, events queue (nothing was lost or duplicated) and
  drain after the load stops. The limiting factor has not been identified yet: it is either the three listener threads
  or the single Python receiver used in the test.
- Every event was delivered exactly once in all runs: delivered equals accepted, with zero duplicates.

These numbers come from one machine, one short run per step, and a trivial receiver. They say nothing about a
production-sized deployment, real network latency, or slow customer endpoints.

---

## Known limitations

PulseHook is a working, tested engine (unit and integration suites run in CI), but it is young. Before relying on it,
note:

- Delivery is **at-least-once**, not exactly-once, and no ordering is guaranteed. Receivers should de-duplicate on
  the `X-PulseHook-Event-Id` header.
- Signing secrets are stored in plain text in the database; see [SECURITY.md](SECURITY.md) for this and other
  security notes.
- There is no data-retention job yet: `webhook_events` and `delivery_attempts` grow until you prune them.
- There is no web UI. The surface is the REST API (described by `openapi.yaml`) and Prometheus metrics.
- Circuit-breaker state is shared across instances through Redis, but each instance keeps its own sliding window.
- Throughput beyond the numbers above, behaviour over days, and multi-node scaling have not been measured.

---

## Development

```bash
./mvnw test        # unit tests, no Docker needed
./mvnw verify      # unit + integration tests (Testcontainers: Docker must be running)
./mvnw verify -Dit.test=OutboxIT      # one integration test
```

- Schema changes are **Liquibase** changesets only (`liquibase/changelog/migrations/`); the app validates the schema
  but never changes it. The three files in `initial-schema/` are a frozen baseline.
- Settings live in one typed class, `config/PulseHookProperties`. Add new knobs there.
- Code is organised by feature under `com.github.fahad_charolia.pulseHook`: `tenant`, `endpoint`, `event`, `delivery`,
  `retry`, `dlq`, `circuitbreaker`, `ratelimit`, `security`, `messaging`, `outbox`, `observability`, `config`, `common`.

---

## Contributing, security and license

- Contributions are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md).
- To report a vulnerability, follow [SECURITY.md](SECURITY.md) (please do not open a public issue).
- Licensed under the [MIT License](LICENSE). Copyright (c) 2026 Fahad Charolia.
