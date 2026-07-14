package com.github.fahad_charolia.pulseHook.circuitbreaker;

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

    // One CB per endpoint_id — ConcurrentHashMap is the in-memory cache.
    // Redis is the durable, cross-instance source of truth.
    private final ConcurrentHashMap<String, CircuitBreaker> localCache = new ConcurrentHashMap<>();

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
        return localCache.computeIfAbsent(endpointId, id-> {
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
