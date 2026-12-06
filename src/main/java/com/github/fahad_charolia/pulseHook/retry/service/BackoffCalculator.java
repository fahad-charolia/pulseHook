package com.github.fahad_charolia.pulseHook.retry.service;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.retry.dto.BackoffStrategy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.random.RandomGenerator;

@Component
public class BackoffCalculator {

    private static final double EXPONENTIAL_MULTIPLIER = 5.0;

    private final long baseDelayMs;
    private final long maxDelayMs;
    private final RandomGenerator random;

    @Autowired
    public BackoffCalculator(PulseHookProperties properties) {
        this(properties.getRetry().getBaseDelayMs(), properties.getRetry().getMaxDelay().toMillis(), new SecureRandom());
    }

    // Test seam: deterministic randomness and explicit bounds.
    public BackoffCalculator(long baseDelayMs, long maxDelayMs, RandomGenerator random) {
        this.baseDelayMs = baseDelayMs;
        this.maxDelayMs = maxDelayMs;
        this.random = random;
    }

    /**
     * Calculates the exact instant the next retry attempt should occur.
     *
     * @param attemptNumber The current attempt index (1-based, where 1 is the initial dispatch)
     * @param strategy      The chosen strategy (EXPONENTIAL, LINEAR, FIXED)
     */
    public Instant nextRetryAt(int attemptNumber, BackoffStrategy strategy) {
        long targetDelayMs = delayMillis(attemptNumber, strategy);

        long finalDelayMs;
        if (strategy == BackoffStrategy.FIXED) {
            // Fixed delay bypasses jitter to honour strict windows
            finalDelayMs = targetDelayMs;
        } else {
            // Full jitter: random value between 0 and the strategy ceiling. Breaks up thundering-herd retry
            // spikes on destination servers.
            finalDelayMs = (long) (random.nextDouble() * targetDelayMs);
        }

        return Instant.now().plusMillis(finalDelayMs);
    }

    /** Deterministic ceiling of the backoff window for the given attempt (before jitter). */
    public long delayMillis(int attemptNumber, BackoffStrategy strategy) {
        // Attempt 1 is the first real failure and yields the delay before attempt 2, hence (attemptNumber - 1).
        int step = Math.max(0, attemptNumber - 1);

        double rawDelay = switch (strategy) {
            case EXPONENTIAL -> baseDelayMs * Math.pow(EXPONENTIAL_MULTIPLIER, step);
            case LINEAR -> (double) baseDelayMs * (step + 1);
            case FIXED -> baseDelayMs;
        };

        // Compare as double so a huge exponent cannot overflow a long before the cap is applied.
        return (long) Math.min(rawDelay, (double) maxDelayMs);
    }

}
