package com.workshop.transport.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Verifies retry jitter bounds, exponential caps, budget saturation, and reset behavior. */
class JitteredExponentialBackoffTest {

    @Test
    void appliesJitterAndCapsTheRetryBudget() {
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
    void validatesSettingsAndRandomSamples() {
        assertThrows(NullPointerException.class, () -> new JitteredExponentialBackoff(
                null, Duration.ofSeconds(1), 0.2, 1, () -> 0.5));
        assertThrows(NullPointerException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), null, 0.2, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ZERO, Duration.ofSeconds(1), 0.2, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofMillis(1), Double.NaN, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofMillis(1), 0.2, 0, () -> 0.5));
        assertThrows(NullPointerException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), 0.2, 1, null));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofSeconds(2), Duration.ofSeconds(1), 0.2, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofSeconds(-1), Duration.ofSeconds(1), 0.2, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(Long.MAX_VALUE), 0.2, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), -0.1, 1, () -> 0.5));
        assertThrows(IllegalArgumentException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), 1.1, 1, () -> 0.5));
        assertThrows(IllegalStateException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), 0.2, 1, () -> 1.5).nextDelay());
        assertThrows(IllegalStateException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), 0.2, 1, () -> Double.NaN).nextDelay());
        assertThrows(IllegalStateException.class, () -> new JitteredExponentialBackoff(
                Duration.ofMillis(1), Duration.ofSeconds(1), 0.2, 1, () -> -0.1).nextDelay());
    }
}