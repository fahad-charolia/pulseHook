package com.github.fahad_charolia.pulseHook.circuitbreaker;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

@Component
@Slf4j
@RequiredArgsConstructor
public class CircuitBreakerStateStore {

    private final static String KEY_PREFIX = "circuit:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper  objectMapper;

    public void setState(String endpointId, String state){
        try {
            CircuitBreakerState circuitBreakerState = new CircuitBreakerState(state, Instant.now().toString());
            redisTemplate.opsForValue().set(KEY_PREFIX + endpointId, objectMapper.writeValueAsString(circuitBreakerState));
        } catch (Exception e) {
            log.error("Failed to persist circuit breaker state for endpoint: {}", endpointId, e);
        }
    }

    public String getState(String endpointId){
        try {
            String rawState = redisTemplate.opsForValue().get(KEY_PREFIX + endpointId);
            if (rawState == null) return null;
            return objectMapper.readValue(rawState, CircuitBreakerState.class).getState();
        } catch (Exception e) {
            log.error("Failed to read circuit breaker state for endpoint: {}", endpointId, e);
            return null;
        }
    }

    public CircuitBreakerState getFullState(String endpointId){
        try {
            String rawState = redisTemplate.opsForValue().get(KEY_PREFIX + endpointId);
            return rawState != null
                    ? objectMapper.readValue(rawState, CircuitBreakerState.class)
                    : new CircuitBreakerState("CLOSED", null);
        } catch (Exception e) {
            return new CircuitBreakerState("CLOSED", null);
        }
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class CircuitBreakerState {
        private String state;               // CLOSED | OPEN | HALF_OPEN
        private String lastTransitionAt;    // ISO-8601 instant
    }

}
