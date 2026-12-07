package com.github.fahad_charolia.pulseHook.event;

import com.github.fahad_charolia.pulseHook.common.util.SnowflakeIdGenerator;
import com.github.fahad_charolia.pulseHook.event.dto.IdempotencyResult;
import com.github.fahad_charolia.pulseHook.event.service.IdempotencyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Redis being down must never fail ingestion: the DB unique constraint is the durable fallback. */
class IdempotencyServiceTest {

    private ValueOperations<String, String> ops;
    private IdempotencyService service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        SnowflakeIdGenerator ids = mock(SnowflakeIdGenerator.class);
        when(ids.nextId()).thenReturn(42L);
        service = new IdempotencyService(redis, ids);
    }

    @Test
    void newKey_isClaimed() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        IdempotencyResult r = service.checkAndSet("ten_1", "k");
        assertThat(r.isNew()).isTrue();
        assertThat(r.getNewEventId()).isEqualTo("evt_42");
    }

    @Test
    void redisCommandTimeout_fallsThroughAsNewEvent() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenThrow(new QueryTimeoutException("Redis command timed out"));
        assertThat(service.checkAndSet("ten_1", "k").isNew()).isTrue();
    }

    @Test
    void redisConnectionFailure_fallsThroughAsNewEvent() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenThrow(new RedisConnectionFailureException("refused"));
        assertThat(service.checkAndSet("ten_1", "k").isNew()).isTrue();
    }
}
