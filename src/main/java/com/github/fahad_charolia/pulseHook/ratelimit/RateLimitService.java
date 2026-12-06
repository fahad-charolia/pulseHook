package com.github.fahad_charolia.pulseHook.ratelimit;

import com.github.fahad_charolia.pulseHook.common.exception.ApiException;
import com.github.fahad_charolia.pulseHook.common.exception.RateLimitExceededException;
import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.tenant.domain.enums.TenantTier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class RateLimitService {

    private final StringRedisTemplate redis;
    private final PulseHookProperties properties;

    /** Events per minute for a tier; a configured value <= 0 means unlimited. */
    long limitFor(TenantTier tier) {
        PulseHookProperties.RateLimit cfg = properties.getRatelimit();
        TenantTier effective = tier != null ? tier : TenantTier.FREE;
        return switch (effective) {
            case FREE -> cfg.getFreePerMinute();
            case PRO -> cfg.getProPerMinute();
            case ENTERPRISE -> cfg.getEnterprisePerMinute();
        };
    }

    // Overridable in tests.
    long nowEpochSeconds() {
        return Instant.now().getEpochSecond();
    }

    public RateLimitStatus checkLimit(Tenant tenant) {
        long limit = limitFor(tenant.getTier());
        if (limit <= 0) return RateLimitStatus.unlimited();

        try {
            return slidingWindow(tenant, limit);
        } catch (DataAccessException ex) {
            // Redis is unreachable. The policy is configurable: availability (accept) vs strictness (503).
            if (properties.getRatelimit().isFailOpen()) {
                log.warn("Rate limiter unavailable (Redis down) - failing OPEN for tenant={}: {}", tenant.getTenantId(), ex.getMessage());
                return RateLimitStatus.unlimited();
            }
            log.error("Rate limiter unavailable (Redis down) - failing CLOSED for tenant={}", tenant.getTenantId(), ex);
            throw new ApiException("RATE_LIMITER_UNAVAILABLE", "Rate limiter is temporarily unavailable", 503);
        }
    }

    private RateLimitStatus slidingWindow(Tenant tenant, long limit) {
        long nowEpoch   = nowEpochSeconds();
        long curMinute  = nowEpoch / 60;
        long prevMinute = curMinute - 1;
        double elapsed  = (nowEpoch % 60) / 60.0; // 0.0 – 1.0 through this minute

        String curKey  = "ratelimit:" + tenant.getTenantId() + ":" + curMinute;
        String prevKey = "ratelimit:" + tenant.getTenantId() + ":" + prevMinute;

        // Claim a slot FIRST with an atomic INCR, then decide. A read-then-increment lets N concurrent requests
        // (threads or instances) all read the same count and all pass, overshooting the limit.
        Long incremented = redis.opsForValue().increment(curKey);
        redis.expire(curKey, Expiration.from(2, TimeUnit.MINUTES));
        long curCount = (incremented != null ? incremented : 1L) - 1L; // count BEFORE this request

        String prevRaw = redis.opsForValue().get(prevKey);
        long prevCount = prevRaw != null ? Long.parseLong(prevRaw) : 0L;

        // Sliding window counter: weight previous minute by how much of it still "overlaps"
        double slidingCount = curCount + prevCount * (1.0 - elapsed);
        long resetEpoch = (curMinute + 1) * 60; // next window boundary

        if (slidingCount >= limit) {
            redis.opsForValue().decrement(curKey); // rejected requests must not consume quota
            long retryAfter = computeRetryAfterSeconds(curCount, prevCount, limit, elapsed);
            throw new RateLimitExceededException(
                    "Rate limit exceeded for tier '" + tenant.getTier() + "': " + limit + " events/minute",
                    new RateLimitStatus(limit, 0, retryAfter, resetEpoch)
            );
        }

        long remaining = Math.max(0, limit - (long) Math.ceil(slidingCount) - 1);
        return new RateLimitStatus(limit, remaining, 0, resetEpoch);
    }

    // Solves for the exact point the sliding count drops back under the limit, rather than assuming a full
    // minute: prevCount's contribution decays linearly to zero as `elapsed` approaches 1.0.
    private long computeRetryAfterSeconds(long curCount, long prevCount, long limit, double elapsed) {
        if (prevCount == 0) {
            // Only the current window is over — nothing decays until it rolls over.
            return (long) Math.ceil(60 * (1.0 - elapsed));
        }
        double excess = curCount + prevCount * (1.0 - elapsed) - limit;
        double secondsToDecay = (excess / prevCount) * 60.0;
        double secondsLeftInWindow = 60 * (1.0 - elapsed);
        return (long) Math.ceil(Math.min(secondsToDecay, secondsLeftInWindow));
    }

}
