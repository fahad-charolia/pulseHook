package com.github.fahad_charolia.pulseHook.delivery.worker;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Rate-limits the recovery job per event+attempt. Without it, an event that is merely waiting in a long Kafka queue
 * keeps looking "stuck" and is republished on every recovery tick, multiplying the backlog and the deliveries.
 * Implemented as a Redis SET NX with a TTL; if Redis is unavailable we fail open (recover anyway) because a
 * duplicate is better than a lost event.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RecoveryCooldown {

    private final StringRedisTemplate redis;
    private final PulseHookProperties properties;

    /** @return true if this event/attempt may be republished now (and starts its cooldown). */
    public boolean tryAcquire(String eventId, int attemptNumber, String targetEndpointId) {
        try {
            String key = "recovery:" + eventId + ":" + attemptNumber + ":" + (targetEndpointId == null ? "all" : targetEndpointId);
            Boolean acquired = redis.opsForValue().setIfAbsent(key, "1", properties.getRecovery().getCooldown());
            return acquired == null || acquired;
        } catch (Exception ex) {
            log.warn("Recovery cooldown unavailable ({}), allowing republish of event={}", ex.getMessage(), eventId);
            return true;
        }
    }
}
