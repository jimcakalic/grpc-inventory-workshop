package com.workshop.transport.retry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Verifies retry jitter bounds, exponential caps, budget saturation, validation, and reset behavior. */
class JitteredExponentialBackoffTest {

    @Test
    void keepsRandomizedDelaysWithinSymmetricJitterBounds() {
        final AtomicInteger sample = new AtomicInteger();
        final JitteredExponentialBackoff backoff = new JitteredExponentialBackoff(
                Duration.ofMillis(100),
                Duration.ofSeconds(1),
                0.25,
                3,
                () -> sample.getAndIncrement() == 0 ? 0.0 : 1.0);

        assertEquals(Duration.ofMillis(75), backoff.nextDelay());
        backoff.reset();
        assertEquals(Duration.ofMillis(125), backoff.nextDelay());
    }

    @Test
    void capsExponentialGrowthAndKeepsRetriesAtTheCapAfterBudget() {
        final JitteredExponentialBackoff backoff = new JitteredExponentialBackoff(
                Duration.ofMillis(100),
                Duration.ofMillis(250),
                0.0,
                2,
                () -> 0.5);

        assertEquals(Duration.ofMillis(100), backoff.nextDelay());
        assertEquals(Duration.ofMillis(200), backoff.nextDelay());
        assertEquals(Duration.ofMillis(250), backoff.nextDelay());
        assertEquals(Duration.ofMillis(250), backoff.nextDelay());
    }

    @Test
    void continuesApplyingJitterAfterTheRetryBudgetReachesTheCap() {
        final AtomicInteger sample = new AtomicInteger();
        final JitteredExponentialBackoff backoff = new JitteredExponentialBackoff(
                Duration.ofMillis(100),
                Duration.ofMillis(250),
                0.25,
                2,
                () -> sample.getAndIncrement() == 1 ? 1.0 : 0.0);

        assertEquals(Duration.ofMillis(75), backoff.nextDelay());
        assertEquals(Duration.ofMillis(250), backoff.nextDelay());
        assertEquals(Duration.ofNanos(187_500_000), backoff.nextDelay());
        backoff.reset();
        assertEquals(Duration.ofMillis(75), backoff.nextDelay());
    }

    @Test
    void movesToConfiguredMaximumWhenTheExponentialRetryBudgetIsConsumed() {
        final JitteredExponentialBackoff backoff = new JitteredExponentialBackoff(
                Duration.ofMillis(100),
                Duration.ofSeconds(2),
                0.0,
                1,
                () -> 0.5);

        assertEquals(Duration.ofMillis(100), backoff.nextDelay());
        assertEquals(Duration.ofSeconds(2), backoff.nextDelay());
        assertEquals(Duration.ofSeconds(2), backoff.nextDelay());
    }

    @Test
    void validatesSettingsAndRandomSamples() {
        assertThrows(NullPointerException.class, () -> new JitteredExponentialBackoff(
                null, Duration.ofSeconds(1), 0.2, 1, () -> 0.5));
        assertThrows(NullPointerException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), null, 0.2, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ZERO, Duration.ofSeconds(1), 0.2, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(-1), Duration.ofSeconds(1), 0.2, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofSeconds(2), Duration.ofSeconds(1), 0.2, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(Long.MAX_VALUE), 0.2, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), Double.NaN, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), -0.1, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), 1.1, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), 0.2, 0, () -> 0.5));
        assertThrows(NullPointerException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), 0.2, 1, null));
        assertThrows(IllegalStateException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), 0.2, 1, () -> -0.1).nextDelay());
        assertThrows(IllegalStateException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), 0.2, 1, () -> Double.NaN).nextDelay());
        assertThrows(IllegalStateException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), 0.2, 1, () -> 1.1).nextDelay());
    }
}