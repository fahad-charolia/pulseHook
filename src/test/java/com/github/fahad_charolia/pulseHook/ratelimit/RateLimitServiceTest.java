package com.github.fahad_charolia.pulseHook.ratelimit;

import com.github.fahad_charolia.pulseHook.common.exception.ApiException;
import com.github.fahad_charolia.pulseHook.common.exception.RateLimitExceededException;
import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.tenant.domain.enums.TenantTier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RateLimitServiceTest {

    // minute 1000, 30s in => elapsed = 0.5
    private static final long NOW = 1000L * 60 + 30;

    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;
    private final Map<String, Long> counters = new HashMap<>();
    private PulseHookProperties props;
    private RateLimitService service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        // behave like Redis: INCR / GET / DECR on a map
        when(ops.increment(anyString())).thenAnswer(i -> counters.merge(i.getArgument(0), 1L, Long::sum));
        when(ops.decrement(anyString())).thenAnswer(i -> counters.merge(i.getArgument(0), -1L, Long::sum));
        when(ops.get(anyString())).thenAnswer(i -> {
            Long v = counters.get((String) i.getArgument(0));
            return v == null ? null : String.valueOf(v);
        });
        props = new PulseHookProperties();
        props.getRatelimit().setFreePerMinute(3);
        service = new RateLimitService(redis, props) {
            @Override long nowEpochSeconds() { return NOW; }
        };
    }

    private Tenant tenant(TenantTier tier) {
        Tenant t = new Tenant();
        t.setTenantId("ten_1");
        t.setTier(tier);
        return t;
    }

    @Test
    void requestsUnderTheLimit_areAcceptedWithRemainingCount() {
        RateLimitStatus first = service.checkLimit(tenant(TenantTier.FREE));
        assertThat(first.limit()).isEqualTo(3);
        assertThat(first.remaining()).isEqualTo(2);
        assertThat(service.checkLimit(tenant(TenantTier.FREE)).remaining()).isEqualTo(1);
        assertThat(service.checkLimit(tenant(TenantTier.FREE)).remaining()).isZero();
    }

    @Test
    void requestOverTheLimit_isRejectedAndDoesNotConsumeQuota() {
        for (int i = 0; i < 3; i++) service.checkLimit(tenant(TenantTier.FREE));

        assertThatThrownBy(() -> service.checkLimit(tenant(TenantTier.FREE)))
                .isInstanceOf(RateLimitExceededException.class)
                .satisfies(ex -> {
                    RateLimitStatus s = ((RateLimitExceededException) ex).getStatus();
                    assertThat(s.limit()).isEqualTo(3);
                    assertThat(s.remaining()).isZero();
                    assertThat(s.retryAfterSeconds()).isBetween(1L, 30L); // rest of the minute
                    assertThat(s.resetEpochSeconds()).isEqualTo(1001L * 60);
                });

        // rejected calls are rolled back, so the counter stays at the limit however often the client retries
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> service.checkLimit(tenant(TenantTier.FREE))).isInstanceOf(RateLimitExceededException.class);
        }
        assertThat(counters.get("ratelimit:ten_1:1000")).isEqualTo(3L);
    }

    @Test
    void previousMinute_countsProportionallyToItsRemainingOverlap() {
        props.getRatelimit().setFreePerMinute(10);
        counters.put("ratelimit:ten_1:999", 10L); // elapsed 0.5 => contributes 5
        // 5 requests fit (5 + 5 = 10 is the limit)
        for (int i = 0; i < 5; i++) service.checkLimit(tenant(TenantTier.FREE));
        assertThatThrownBy(() -> service.checkLimit(tenant(TenantTier.FREE))).isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    void tiersUseTheirConfiguredLimits() {
        assertThat(service.limitFor(TenantTier.FREE)).isEqualTo(3);
        assertThat(service.limitFor(TenantTier.PRO)).isEqualTo(10_000);
        assertThat(service.limitFor(null)).isEqualTo(3);
    }

    @Test
    void unlimitedTier_neverTouchesRedis() {
        props.getRatelimit().setEnterprisePerMinute(0);
        RateLimitStatus status = service.checkLimit(tenant(TenantTier.ENTERPRISE));
        assertThat(status).isEqualTo(RateLimitStatus.unlimited());
        verifyNoInteractions(redis);
    }

    @Test
    void redisDown_failOpen_acceptsTheRequest() {
        when(ops.increment(anyString())).thenThrow(new RedisConnectionFailureException("down"));
        props.getRatelimit().setFailOpen(true);
        assertThat(service.checkLimit(tenant(TenantTier.FREE))).isEqualTo(RateLimitStatus.unlimited());
    }

    @Test
    void redisDown_failClosed_answers503() {
        when(ops.increment(anyString())).thenThrow(new RedisConnectionFailureException("down"));
        props.getRatelimit().setFailOpen(false);
        assertThatThrownBy(() -> service.checkLimit(tenant(TenantTier.FREE)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getHttpStatus()).isEqualTo(503));
        verify(ops, never()).decrement(anyString());
    }
}
