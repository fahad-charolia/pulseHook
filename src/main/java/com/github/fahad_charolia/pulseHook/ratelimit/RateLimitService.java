package com.github.fahad_charolia.pulseHook.ratelimit;

import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.tenant.domain.enums.TenantTier;
import com.github.fahad_charolia.pulseHook.common.exception.RateLimitExceededException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class RateLimitService {

    private final StringRedisTemplate redis;

    // Tier limits (events per minute)
    private static final Map<TenantTier, Integer> TIER_LIMITS = Map.of(
            TenantTier.FREE,100,
            TenantTier.PRO,10_000,
            TenantTier.ENTERPRISE, Integer.MAX_VALUE
    );

    public RateLimitStatus checkLimit(Tenant tenant) {
        Integer limit = TIER_LIMITS.getOrDefault(tenant.getTier(), 100);
        if (limit == Integer.MAX_VALUE) return RateLimitStatus.unlimited(); // enterprise: skip check

        long nowEpoch   = Instant.now().getEpochSecond();
        long curMinute  = nowEpoch / 60;
        long prevMinute = curMinute - 1;
        double elapsed  = (nowEpoch % 60) / 60.0; // 0.0 – 1.0 through this minute

        String curKey  = "ratelimit:" + tenant.getTenantId() + ":" + curMinute;
        String prevKey = "ratelimit:" + tenant.getTenantId() + ":" + prevMinute;

        String curRaw  = redis.opsForValue().get(curKey);
        String prevRaw = redis.opsForValue().get(prevKey);

        long curCount  = curRaw  != null ? Long.parseLong(curRaw)  : 0L;
        long prevCount = prevRaw != null ? Long.parseLong(prevRaw) : 0L;

        // Sliding window counter: weight previous minute by how much of it still "overlaps"
        double slidingCount = curCount + prevCount * (1.0 - elapsed);
        long resetEpoch = (curMinute + 1) * 60; // next window boundary

        if (slidingCount >= limit) {
            long retryAfter = computeRetryAfterSeconds(curCount, prevCount, limit, elapsed);
            throw new RateLimitExceededException(
                    "Rate limit exceeded for tier '" + tenant.getTier() + "': " + limit + " events/minute",
                    new RateLimitStatus(limit, 0, retryAfter, resetEpoch)
            );
        }

        // Increment current window; expire after 2 minutes (covers the previous bucket too)
        redis.opsForValue().increment(curKey);
        redis.expire(curKey, Expiration.from(2, TimeUnit.MINUTES));

        long remaining = Math.max(0, limit - (long) Math.ceil(slidingCount) - 1);
        return new RateLimitStatus(limit, remaining, 0, resetEpoch);
    }

    // Solves for the exact point the sliding count drops back under the limit,
    // rather than assuming a full minute — prevCount's contribution decays
    // linearly to zero as `elapsed` approaches 1.0, so if prevCount alone is
    // enough to explain the excess, the wait can be much shorter than 60s.
    private long computeRetryAfterSeconds(long curCount, long prevCount, int limit, double elapsed) {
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
