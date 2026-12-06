package com.github.fahad_charolia.pulseHook.circuitbreaker;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
@Slf4j
public class CircuitBreakerManager {

    private final io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry circuitBreakerRegistry;
    private final CircuitBreakerStateStore stateStore;
    private final CircuitBreakerEventListener eventListener;
    private final MeterRegistry meterRegistry;
    private final PulseHookProperties properties;

    // One CB per endpoint_id — ConcurrentHashMap is the in-memory cache.
    // Redis is the durable, cross-instance source of truth.
    private final ConcurrentHashMap<String, CircuitBreaker> localCache = new ConcurrentHashMap<>();

    // When this instance last compared an endpoint's breaker with Redis (throttles the Redis reads).
    private final ConcurrentHashMap<String, Long> lastSyncNanos = new ConcurrentHashMap<>();

    @PostConstruct
    public void initMetricsBinding(){
        // Register circuit breaker registry to micrometer registry - gets circuit state gauge + call metrics automatically
        // Binds all CircuitBreaker instances at once and registers event consumers to dynamically bind newly created instances
        TaggedCircuitBreakerMetrics
                .ofCircuitBreakerRegistry(circuitBreakerRegistry)
                .bindTo(meterRegistry);

        log.debug("CircuitBreakerRegistry globally bound to Micrometer.");
    }

    public CircuitBreaker getOrCreate(String endpointId){
        CircuitBreaker breaker = localCache.computeIfAbsent(endpointId, id-> {
            CircuitBreaker circuitBreaker = circuitBreakerRegistry.circuitBreaker(id);

            // On first creation in this JVM instance, restore state from Redis.
            // Another worker may have already opened this circuit.
            restoreStateFromRedis(circuitBreaker, id);

            // Register event listeners — state changes update Redis and metrics
            circuitBreaker.getEventPublisher()
                    .onStateTransition(eventListener::onStateTransition)
                    .onCallNotPermitted(eventListener::onCallNotPermitted)
                    .onSuccess(eventListener::onSuccess)
                    .onError(eventListener::onError);

            log.info("Circuit breaker created for endpointId: {} with initialState: {}", id, circuitBreaker.getState());

            return circuitBreaker;
        });

        // Another instance may have opened/closed this circuit since we last looked (or an admin reset it).
        syncFromStoreIfDue(endpointId, breaker);
        return breaker;
    }

    // Adopt the shared (Redis) state when it differs from the local one, at most once per sync-interval.
    // Without this, instances only read Redis at first use and each would keep hammering a dead endpoint
    // until its own sliding window filled up.
    void syncFromStoreIfDue(String endpointId, CircuitBreaker breaker) {
        long interval = properties.getCircuitbreaker().getSyncInterval().toNanos();
        long now = System.nanoTime();
        Long last = lastSyncNanos.get(endpointId);
        if (interval > 0 && last != null && now - last < interval) return;
        lastSyncNanos.put(endpointId, now);

        String stored = stateStore.getState(endpointId); // null when absent or Redis unreachable
        if (stored == null) return;

        CircuitBreaker.State local = breaker.getState();
        if (local.name().equals(stored)) return;

        switch (stored) {
            case "OPEN" -> {
                if (local == CircuitBreaker.State.CLOSED || local == CircuitBreaker.State.HALF_OPEN) {
                    breaker.transitionToOpenState();
                }
            }
            case "HALF_OPEN" -> {
                if (local == CircuitBreaker.State.OPEN) breaker.transitionToHalfOpenState();
            }
            case "CLOSED" -> {
                if (local == CircuitBreaker.State.OPEN || local == CircuitBreaker.State.HALF_OPEN) {
                    breaker.transitionToClosedState();
                }
            }
            default -> { }
        }
        log.info("Circuit breaker for endpoint={} synced from shared state: {} -> {}", endpointId, local, stored);
    }

    public String getState(String endpointId) {
        CircuitBreaker circuitBreaker = localCache.get(endpointId);
        if (circuitBreaker != null) return circuitBreaker.getState().name();
        // Not in local cache yet — check Redis (another instance may know about it)
        String redisState = stateStore.getState(endpointId);
        return redisState != null ? redisState : "CLOSED";
    }

    // Called by management API to reset a circuit manually
    public void reset(String endpointId) {
        CircuitBreaker circuitBreaker = localCache.get(endpointId);
        if (circuitBreaker != null) circuitBreaker.transitionToClosedState();
        stateStore.setState(endpointId, "CLOSED");
        log.info("Circuit breaker manually reset for endpoint={}", endpointId);
    }

    private void restoreStateFromRedis(CircuitBreaker circuitBreaker, String endpointId) {
        String storedState = stateStore.getState(endpointId);
        if (storedState == null) return;

        switch (storedState){
            case "OPEN" -> circuitBreaker.transitionToOpenState();
            case "HALF_OPEN" -> circuitBreaker.transitionToHalfOpenState();
            default -> {}
        }
        log.info("Restored circuit breaker state:{} for endpoint: {}", storedState, endpointId);
    }

}
