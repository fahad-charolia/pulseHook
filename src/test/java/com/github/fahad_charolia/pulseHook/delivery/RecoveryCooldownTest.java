package com.github.fahad_charolia.pulseHook.delivery;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.delivery.worker.RecoveryCooldown;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RecoveryCooldownTest {

    private ValueOperations<String, String> ops;
    private RecoveryCooldown cooldown;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        PulseHookProperties props = new PulseHookProperties();
        props.getRecovery().setCooldown(Duration.ofMinutes(7));
        cooldown = new RecoveryCooldown(redis, props);
    }

    @Test
    void firstRepublish_isAllowed_andStartsTheCooldown() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        assertThat(cooldown.tryAcquire("evt_1", 2, "ep_1")).isTrue();
        verify(ops).setIfAbsent("recovery:evt_1:2:ep_1", "1", Duration.ofMinutes(7));
    }

    @Test
    void republishDuringCooldown_isDenied() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        assertThat(cooldown.tryAcquire("evt_1", 1, null)).isFalse();
        verify(ops).setIfAbsent(eq("recovery:evt_1:1:all"), anyString(), any(Duration.class));
    }

    @Test
    void redisDown_failsOpen_soNoEventIsLost() {
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenThrow(new RedisConnectionFailureException("down"));
        assertThat(cooldown.tryAcquire("evt_1", 1, null)).isTrue();
    }
}
