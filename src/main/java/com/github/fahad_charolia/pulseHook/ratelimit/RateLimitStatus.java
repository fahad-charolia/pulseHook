package com.github.fahad_charolia.pulseHook.ratelimit;

public record RateLimitStatus(long limit, long remaining, long retryAfterSeconds, long resetEpochSeconds) {

    public static RateLimitStatus unlimited() {
        return new RateLimitStatus(-1L, -1L, 0L, 0L);
    }

}
