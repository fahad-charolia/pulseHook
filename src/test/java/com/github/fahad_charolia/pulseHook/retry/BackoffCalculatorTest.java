package com.github.fahad_charolia.pulseHook.retry;

import com.github.fahad_charolia.pulseHook.retry.dto.BackoffStrategy;
import com.github.fahad_charolia.pulseHook.retry.service.BackoffCalculator;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.random.RandomGenerator;

import static org.assertj.core.api.Assertions.assertThat;

class BackoffCalculatorTest {

    private static final long BASE = 1_000;
    private static final long MAX = 100_000;

    private BackoffCalculator calculator(double random) {
        RandomGenerator fixed = new java.util.Random() {
            @Override public double nextDouble() { return random; }
        };
        return new BackoffCalculator(BASE, MAX, fixed);
    }

    @Test
    void exponential_multipliesByFivePerAttempt() {
        BackoffCalculator c = calculator(1.0);
        assertThat(c.delayMillis(1, BackoffStrategy.EXPONENTIAL)).isEqualTo(1_000);
        assertThat(c.delayMillis(2, BackoffStrategy.EXPONENTIAL)).isEqualTo(5_000);
        assertThat(c.delayMillis(3, BackoffStrategy.EXPONENTIAL)).isEqualTo(25_000);
    }

    @Test
    void linear_growsByBasePerAttempt() {
        BackoffCalculator c = calculator(1.0);
        assertThat(c.delayMillis(1, BackoffStrategy.LINEAR)).isEqualTo(1_000);
        assertThat(c.delayMillis(2, BackoffStrategy.LINEAR)).isEqualTo(2_000);
        assertThat(c.delayMillis(4, BackoffStrategy.LINEAR)).isEqualTo(4_000);
    }

    @Test
    void fixed_isAlwaysBase() {
        BackoffCalculator c = calculator(1.0);
        assertThat(c.delayMillis(1, BackoffStrategy.FIXED)).isEqualTo(1_000);
        assertThat(c.delayMillis(9, BackoffStrategy.FIXED)).isEqualTo(1_000);
    }

    @Test
    void delay_isCappedAtMax_evenWhenExponentWouldOverflow() {
        BackoffCalculator c = calculator(1.0);
        assertThat(c.delayMillis(10, BackoffStrategy.EXPONENTIAL)).isEqualTo(MAX);
        assertThat(c.delayMillis(500, BackoffStrategy.EXPONENTIAL)).isEqualTo(MAX);
    }

    @Test
    void attemptZeroOrNegative_behavesLikeFirstAttempt() {
        BackoffCalculator c = calculator(1.0);
        assertThat(c.delayMillis(0, BackoffStrategy.EXPONENTIAL)).isEqualTo(1_000);
        assertThat(c.delayMillis(-3, BackoffStrategy.LINEAR)).isEqualTo(1_000);
    }

    @Test
    void nextRetryAt_fixedHasNoJitter() {
        Instant before = Instant.now();
        Instant at = calculator(0.0).nextRetryAt(3, BackoffStrategy.FIXED);
        assertThat(Duration.between(before, at).toMillis()).isBetween(990L, 1_500L);
    }

    @Test
    void nextRetryAt_exponentialAppliesFullJitter() {
        Instant before = Instant.now();
        Instant half = calculator(0.5).nextRetryAt(2, BackoffStrategy.EXPONENTIAL); // ceiling 5000 -> 2500
        assertThat(Duration.between(before, half).toMillis()).isBetween(2_400L, 3_000L);

        Instant zero = calculator(0.0).nextRetryAt(2, BackoffStrategy.EXPONENTIAL);
        assertThat(Duration.between(before, zero).toMillis()).isLessThan(500L);
    }
}
