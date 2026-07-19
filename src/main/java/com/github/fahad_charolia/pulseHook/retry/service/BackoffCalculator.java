package com.github.fahad_charolia.pulseHook.retry.service;

import com.github.fahad_charolia.pulseHook.retry.dto.BackoffStrategy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Random;

@Component
public class BackoffCalculator {

    @Value("${pulsehook.retry.base-delay-ms:60000}")
    private long BASE_DELAY_MS; // 1 minute default base
    private static final double EXPONENTIAL_MULTIPLIER = 5.0;
    private static final long MAX_DELAY_MS = 3 * 60 * 60 * 1000L;  // 3 hours cap
    private static final Random RANDOM = new SecureRandom();

    /**
     * Calculates the exact instant the next retry attempt should occur.
     * * @param attemptNumber  The current attempt index (1-based, where 1 is the initial dispatch)
     * @param strategy       The chosen strategy (EXPONENTIAL, LINEAR, FIXED)
     * @return Instant       The exact timestamp for scheduling execution
     */
    public Instant nextRetryAt(int attemptNumber, BackoffStrategy strategy) {
        long targetDelayMs = delayMillis(attemptNumber, strategy);

        long finalDelayMs;
        if (strategy == BackoffStrategy.FIXED) {
            // Fixed delay typically bypasses heavy jitter to honor user strict windows
            finalDelayMs = targetDelayMs;
        } else {
            // Full Jitter: random value between 0 and the calculated strategy ceiling
            // Essential for breaking up thundering herd retry spikes on destination servers
            finalDelayMs = (long) (RANDOM.nextDouble() * targetDelayMs);
        }

        return Instant.now().plusMillis(finalDelayMs);
    }

    /**
     * Deterministic calculation used to find the upper bound/ceiling of the backoff window.
     * Also directly leveraged inside Unit/Integration testing suites.
     */
    public long delayMillis(int attemptNumber, BackoffStrategy strategy) {
        // Attempt 1 means the first real failure. It corresponds to computing the delay for Attempt 2.
        // We use (attemptNumber - 1) to remain consistent with your existing sequence bounds.
        int step = Math.max(0, attemptNumber - 1);

        long rawDelay = switch (strategy) {
            case EXPONENTIAL ->
                    (long) (BASE_DELAY_MS * Math.pow(EXPONENTIAL_MULTIPLIER, step));

            case LINEAR ->
                    BASE_DELAY_MS * (step + 1); // Attempt 1 -> 1m, Attempt 2 -> 2m, Attempt 3 -> 3m

            case FIXED ->
                    BASE_DELAY_MS; // Every single retry happens exactly after the base delay configuration
        };

        // Enforce the maximum system threshold boundary cap
        return Math.min(rawDelay, MAX_DELAY_MS);
    }

}
