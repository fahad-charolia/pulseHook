package com.github.fahad_charolia.pulseHook.service;

import com.github.fahad_charolia.pulseHook.domain.Tenant;
import com.github.fahad_charolia.pulseHook.domain.enums.TenantTier;
import com.github.fahad_charolia.pulseHook.exception.RateLimitExceededException;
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

    public void checkLimit(Tenant tenant) {
        Integer limit = TIER_LIMITS.getOrDefault(tenant.getTier(), 100);
        if (limit == Integer.MAX_VALUE) return; // enterprise: skip check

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

        if (slidingCount >= limit) {
            throw new RateLimitExceededException(
                    "Rate limit exceeded for tier '" + tenant.getTier() + "': " + limit + " events/minute"
            );
        }

        // Increment current window; expire after 2 minutes (covers the previous bucket too)
        redis.opsForValue().increment(curKey);
        redis.expire(curKey, Expiration.from(2, TimeUnit.MINUTES));
    }
}
