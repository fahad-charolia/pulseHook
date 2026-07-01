package com.github.fahad_charolia.pulseHook.service;

import com.github.fahad_charolia.pulseHook.dto.IdempotencyResult;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class IdempotencyService {

    private final StringRedisTemplate stringRedisTemplate;
    private static final Duration TTL = Duration.ofHours(24);

    public IdempotencyResult checkAndSet(String tenantId, String idempotencyKey) {

        String redisKey  = "idempotency:" + tenantId + ":" + idempotencyKey;
        String newEventId = "evt_" + UUID.randomUUID().toString().replace("-", "");

        // SetIfAbsent = Redis SET NX EX.  Returns true if we set it (new event).
        // Returns false if the key already existed (duplicate).
        Boolean wasNew = stringRedisTemplate.opsForValue().setIfAbsent(redisKey, newEventId, TTL);

        if (Boolean.TRUE.equals(wasNew)) {
            // We claimed this key — proceed with the new event ID
            return IdempotencyResult.newEvent(newEventId);
        }

        // Key already exists — return the event ID from the original request
        String existingEventId = stringRedisTemplate.opsForValue().get(redisKey);
        return IdempotencyResult.duplicate(existingEventId);
    }

}
