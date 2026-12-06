package com.github.fahad_charolia.pulseHook.common.util;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Decides this instance's Snowflake node id, so that running 1 or N instances needs no manual numbering.
 * <ol>
 *   <li><b>Explicit</b>: {@code snowflake.node-id} / {@code SNOWFLAKE_NODE_ID} (always wins; you manage uniqueness).</li>
 *   <li><b>Redis lease</b> (default): claim a free number with {@code SET key token NX PX ttl}, keep renewing it while
 *       running, release it on shutdown. A crashed instance's number frees itself after the lease expires. Because a
 *       number can only be held by one live instance, ids can never collide.</li>
 *   <li><b>Host-name hash</b>: used when Redis is unreachable at startup (the app still boots; collisions are possible
 *       but unlikely) or when {@code pulsehook.node-id.strategy=HOSTNAME}.</li>
 * </ol>
 */
@Component
@Slf4j
public class NodeIdAllocator {

    public enum Source { CONFIGURED, REDIS_LEASE, HOSTNAME_HASH }

    static final int NODE_ID_COUNT = 1024; // 10 bits
    private static final String KEY_PREFIX = "pulsehook:node-id:";

    // Renew only if we still own the key; release only if we still own the key.
    private static final DefaultRedisScript<Long> RENEW = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('pexpire', KEYS[1], ARGV[2]) else return 0 end", Long.class);
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end", Long.class);

    private final StringRedisTemplate redis;
    private final PulseHookProperties properties;
    private final Long configuredNodeId;
    private final String ownerToken = UUID.randomUUID().toString();

    private volatile long nodeId = -1;
    private volatile Source source;
    private ScheduledExecutorService renewer;

    public NodeIdAllocator(StringRedisTemplate redis, PulseHookProperties properties,
                           @Value("${snowflake.node-id:#{null}}") Long configuredNodeId) {
        this.redis = redis;
        this.properties = properties;
        this.configuredNodeId = configuredNodeId;
    }

    public synchronized long nodeId() {
        if (source == null) resolve();
        return nodeId;
    }

    public Source source() {
        nodeId();
        return source;
    }

    private void resolve() {
        if (configuredNodeId != null) {
            use(configuredNodeId, Source.CONFIGURED);
            return;
        }
        if (properties.getNodeId().getStrategy() == PulseHookProperties.NodeId.Strategy.AUTO) {
            try {
                long claimed = claimFromRedis();
                use(claimed, Source.REDIS_LEASE);
                startRenewal(claimed);
                return;
            } catch (Exception ex) {
                log.warn("Could not lease a node id from Redis ({}); falling back to a host-name hash. " +
                        "Set SNOWFLAKE_NODE_ID explicitly if you run several instances.", ex.getMessage());
            }
        }
        use(hostnameHash(), Source.HOSTNAME_HASH);
    }

    private void use(long id, Source from) {
        if (id < 0 || id >= NODE_ID_COUNT) {
            throw new IllegalArgumentException("NodeId must be between 0 and " + (NODE_ID_COUNT - 1) + " but was " + id);
        }
        this.nodeId = id;
        this.source = from;
        log.info("Snowflake node id = {} (source: {})", id, from);
    }

    private long claimFromRedis() {
        Duration ttl = properties.getNodeId().getLeaseTtl();
        // Start at a host-dependent offset so simultaneously starting instances rarely contend for the same number.
        int start = (int) hostnameHash();
        for (int i = 0; i < NODE_ID_COUNT; i++) {
            int candidate = (start + i) % NODE_ID_COUNT;
            if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(candidate), ownerToken, ttl))) {
                return candidate;
            }
        }
        throw new IllegalStateException("all " + NODE_ID_COUNT + " node ids are currently leased");
    }

    private void startRenewal(long id) {
        long ttlMs = properties.getNodeId().getLeaseTtl().toMillis();
        long periodMs = Math.max(1_000, ttlMs / 3);
        renewer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "node-id-lease-renewer");
            t.setDaemon(true);
            return t;
        });
        renewer.scheduleWithFixedDelay(() -> renew(id, ttlMs), periodMs, periodMs, TimeUnit.MILLISECONDS);
    }

    void renew(long id, long ttlMs) {
        try {
            Long renewed = redis.execute(RENEW, List.of(key(id)), ownerToken, String.valueOf(ttlMs));
            if (renewed != null && renewed > 0) return;

            // Lease expired (e.g. Redis restarted or was flushed). Take it back if nobody else did.
            if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(id), ownerToken, Duration.ofMillis(ttlMs)))) {
                log.warn("Node id {} lease had expired and was re-claimed", id);
            } else {
                log.error("Node id {} lease LOST to another instance - generated ids may collide. Restart this instance.", id);
            }
        } catch (Exception ex) {
            log.warn("Could not renew node id lease {}: {}", id, ex.getMessage());
        }
    }

    @PreDestroy
    public void release() {
        if (renewer != null) renewer.shutdownNow();
        if (source == Source.REDIS_LEASE) {
            try {
                redis.execute(RELEASE, List.of(key(nodeId)), ownerToken);
                log.info("Released node id {}", nodeId);
            } catch (Exception ex) {
                log.debug("Could not release node id {} (it will expire by itself): {}", nodeId, ex.getMessage());
            }
        }
    }

    static String key(long id) {
        return KEY_PREFIX + id;
    }

    /** Stable number 0-1023 derived from the host name (in Docker/Kubernetes: the unique container/pod name). */
    public static long hostnameHash() {
        String host;
        try {
            host = java.net.InetAddress.getLocalHost().getHostName();
        } catch (java.net.UnknownHostException e) {
            host = UUID.randomUUID().toString();
        }
        return Math.floorMod(host.hashCode(), NODE_ID_COUNT);
    }
}
