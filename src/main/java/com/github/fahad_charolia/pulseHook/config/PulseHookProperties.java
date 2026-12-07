package com.github.fahad_charolia.pulseHook.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Every PulseHook-specific knob in one typed, validated place (prefix {@code pulsehook}).
 * <p>
 * Defaults are safe for a single-node deployment; self-hosters override them with YAML or environment
 * variables, e.g. {@code PULSEHOOK_KAFKA_TOPIC_PARTITIONS=12} or {@code PULSEHOOK_RATELIMIT_FAIL_OPEN=false}.
 * Durations accept {@code 30s}, {@code 5m}, {@code PT1H} ...
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "pulsehook")
public class PulseHookProperties {

    @Valid private Admin admin = new Admin();
    @Valid private Kafka kafka = new Kafka();
    @Valid private Delivery delivery = new Delivery();
    @Valid private Retry retry = new Retry();
    @Valid private Recovery recovery = new Recovery();
    @Valid private RateLimit ratelimit = new RateLimit();
    @Valid private Auth auth = new Auth();
    @Valid private Ssrf ssrf = new Ssrf();
    @Valid private Scheduling scheduling = new Scheduling();
    @Valid private CircuitBreaker circuitbreaker = new CircuitBreaker();
    @Valid private Metrics metrics = new Metrics();
    @Valid private NodeId nodeId = new NodeId();
    @Valid private Outbox outbox = new Outbox();

    @Getter @Setter
    public static class Admin {
        /** Token for /api/v1/internal/admin/**. Required. */
        @NotBlank
        private String token;
    }

    @Getter @Setter
    public static class Kafka {
        @NotBlank private String topic = "webhook-events";
        @NotBlank private String dlqTopic = "webhook-events.DLQ";
        @NotBlank private String deliveryGroupId = "delivery-workers";
        @NotBlank private String dlqGroupId = "dlq-processor";
        /** Create the topics on startup if missing. Turn off when the cluster owner manages topics. */
        private boolean createTopics = true;
        /** Partitions of the main topic = max parallel consumers across ALL instances. */
        @Min(1) private int partitions = 6;
        @Min(1) private int dlqPartitions = 1;
        @Min(1) private short replicationFactor = 1;

        /**
         * What the Kafka record key (and therefore the partition) is made of.
         * TENANT: all of a tenant's events share one partition => strict per-tenant order, but one busy tenant is
         *         limited to ONE consumer thread.
         * TENANT_SPREAD (default): a tenant's events are spread over {@code spreadBuckets} partitions => a busy
         *         tenant gets up to that many consumer threads; order is only kept within a bucket.
         * EVENT: every event is keyed by its own id => best balance, no ordering at all.
         * Retries of one event always land in the same bucket as its first attempt.
         */
        @NotNull private PartitionKey partitionKey = PartitionKey.TENANT_SPREAD;
        /** Number of partitions one tenant can spread over (TENANT_SPREAD only). 1 behaves like TENANT. */
        @Min(1) private int spreadBuckets = 4;

        public enum PartitionKey { TENANT, TENANT_SPREAD, EVENT }
    }

    @Getter @Setter
    public static class Delivery {
        /** Time allowed to open a TCP connection to a customer endpoint. */
        @NotNull private Duration connectTimeout = Duration.ofSeconds(5);
        /** Time allowed to wait for the customer endpoint's response. */
        @NotNull private Duration readTimeout = Duration.ofSeconds(10);
        /** Maximum stored response-body length per attempt. */
        @Min(0) private int maxResponseBodyChars = 4096;
    }

    @Getter @Setter
    public static class Retry {
        /** Base delay of the backoff strategies. */
        @Min(1) private long baseDelayMs = 60_000;
        /** Upper bound of any single backoff delay. */
        @NotNull private Duration maxDelay = Duration.ofHours(3);
        @Min(1) private int batchSize = 100;
        /** Pause between retry-scheduler runs. */
        @NotNull private Duration pollInterval = Duration.ofSeconds(30);
    }

    @Getter @Setter
    public static class Recovery {
        /**
         * An event is only considered "stuck" once it has been in-flight longer than this. Must exceed your
         * worst-case consumer lag, otherwise events still waiting in Kafka get republished (duplicates).
         */
        @NotNull private Duration stuckAfter = Duration.ofMinutes(5);
        /** Minimum time between two recovery republishes of the same event/attempt (marker kept in Redis). */
        @NotNull private Duration cooldown = Duration.ofMinutes(5);
        @Min(1) private int batchSize = 50;
        @NotNull private Duration pollInterval = Duration.ofSeconds(60);
    }

    @Getter @Setter
    public static class RateLimit {
        /** When Redis is unreachable: true = accept the request (availability), false = reject with 503. */
        private boolean failOpen = true;
        /** Events per minute. A value <= 0 means unlimited. */
        private long freePerMinute = 100;
        private long proPerMinute = 10_000;
        private long enterprisePerMinute = 0;
    }

    @Getter @Setter
    public static class Auth {
        /** Cache successful API-key verifications (bcrypt is deliberately slow). Zero disables the cache. */
        @NotNull private Duration cacheTtl = Duration.ofSeconds(60);
        @Min(1) private long cacheMaxSize = 10_000;
    }

    @Getter @Setter
    public static class Ssrf {
        /** Master switch. Disable only for local development against localhost targets. */
        private boolean enabled = true;
        /** Allow loopback / private / link-local targets (10.x, 192.168.x, 127.x, 169.254.x ...). */
        private boolean allowPrivateNetworks = false;
        /** Require https:// for endpoint URLs. */
        private boolean requireHttps = false;
        /** Host names that are always accepted, even when they resolve to a private address. */
        private List<String> allowedHosts = new ArrayList<>();
        /** Host names that are always rejected. */
        private List<String> blockedHosts = new ArrayList<>();
    }

    @Getter @Setter
    public static class Scheduling {
        /** Run retry / recovery / metrics jobs in this instance. Set false on API-only instances. */
        private boolean enabled = true;
    }

    @Getter @Setter
    public static class CircuitBreaker {
        /** How often an instance re-reads a circuit's shared state from Redis (0 = every call). */
        @NotNull private Duration syncInterval = Duration.ofSeconds(5);
    }

    @Getter @Setter
    public static class Metrics {
        /** Add endpoint_id to delivery metrics. High cardinality: leave off for many endpoints. */
        private boolean endpointTag = false;
        /** Add tenant_id to delivery metrics. */
        private boolean tenantTag = true;
        @Min(5) @Max(3600) private int queueGaugeRefreshSeconds = 60;
    }

    /**
     * How an instance gets its unique Snowflake node id (0-1023). Nothing to configure for 1 or N instances:
     * AUTO claims a free id from Redis. An explicit {@code snowflake.node-id} / {@code SNOWFLAKE_NODE_ID} always wins.
     */
    @Getter @Setter
    public static class NodeId {
        public enum Strategy {
            /** explicit id, else a Redis lease, else a hash of the host name. */
            AUTO,
            /** never touch Redis: hash of the host name (collision risk grows with instance count). */
            HOSTNAME
        }

        private Strategy strategy = Strategy.AUTO;
        /** A crashed instance's id becomes reusable after this long. Renewed every third of it. */
        @NotNull private Duration leaseTtl = Duration.ofSeconds(30);
    }

    /** Transactional outbox: messages are stored with the business data and relayed to Kafka afterwards. */
    @Getter @Setter
    public static class Outbox {
        /** Pause between relay polls. A commit also wakes the relay at once, so this is only the safety-net interval. */
        @NotNull private Duration pollInterval = Duration.ofMillis(500);
        /** Rows relayed per transaction. */
        @Min(1) private int batchSize = 100;
        /** Max time to wait for the broker to acknowledge one batch. */
        @NotNull private Duration sendTimeout = Duration.ofSeconds(20);
        /** Upper bound on consecutive batches per run, so one run cannot monopolise the thread. */
        @Min(1) private int maxBatchesPerRun = 20;
        /** How often the backlog gauges are refreshed. */
        @NotNull private Duration metricsRefresh = Duration.ofSeconds(10);
    }
}
