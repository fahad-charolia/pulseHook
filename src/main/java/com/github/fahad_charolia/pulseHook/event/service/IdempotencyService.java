package com.github.fahad_charolia.pulseHook.event.service;

import com.github.fahad_charolia.pulseHook.event.dto.IdempotencyResult;
import com.github.fahad_charolia.pulseHook.common.util.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Service
@RequiredArgsConstructor
@Slf4j
public class IdempotencyService {

    private final StringRedisTemplate stringRedisTemplate;
    private final SnowflakeIdGenerator snowflakeIdGenerator;

    private static final Duration TTL = Duration.ofHours(24);

    public IdempotencyResult checkAndSet(String tenantId, String idempotencyKey) {

        String redisKey  = "idempotency:" + tenantId + ":" + idempotencyKey;
        String newEventId = "evt_" + snowflakeIdGenerator.nextId();

        try {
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
        } catch (RedisConnectionFailureException | QueryTimeoutException ex) {
            // Redis is unavailable. Log a warning and let the request proceed.
            // The PostgreSQL UNIQUE constraint in EventIngestionService is the
            // durable fallback — it will catch any actual duplicate at the DB level.
            log.warn("Redis unavailable for idempotency check (tenant={}, key={}). Falling through to DB constraint.", tenantId, idempotencyKey);
            return IdempotencyResult.newEvent(newEventId);
        }

    }

}
