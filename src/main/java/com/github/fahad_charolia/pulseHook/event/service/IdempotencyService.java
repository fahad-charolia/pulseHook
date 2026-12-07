package com.github.fahad_charolia.pulseHook.event.service;

import com.github.fahad_charolia.pulseHook.event.dto.IdempotencyResult;
import com.github.fahad_charolia.pulseHook.common.util.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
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

        String redisKey  = redisKey(tenantId, idempotencyKey);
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
        } catch (DataAccessException ex) {
            // Any Redis failure (connection refused, command timeout, ...) is a Spring DataAccessException.
            // Redis is unavailable. Log a warning and let the request proceed.
            // The PostgreSQL UNIQUE constraint in EventIngestionService is the
            // durable fallback — it will catch any actual duplicate at the DB level.
            log.warn("Redis unavailable for idempotency check (tenant={}, key={}). Falling through to DB constraint.", tenantId, idempotencyKey);
            return IdempotencyResult.newEvent(newEventId);
        }

    }

    // Undo a claim whose event was never persisted (transaction rolled back). Otherwise the key stays
    // for 24h and every client retry is answered with "duplicate" of an event that does not exist.
    // Only deletes the key if it still holds OUR event id, so we never remove someone else's claim.
    public void release(String tenantId, String idempotencyKey, String eventId) {
        String redisKey = redisKey(tenantId, idempotencyKey);
        try {
            if (eventId.equals(stringRedisTemplate.opsForValue().get(redisKey))) {
                stringRedisTemplate.delete(redisKey);
            }
        } catch (Exception ex) {
            log.warn("Could not release idempotency key {} after rollback", redisKey, ex);
        }
    }

    private static String redisKey(String tenantId, String idempotencyKey) {
        return "idempotency:" + tenantId + ":" + idempotencyKey;
    }

}
