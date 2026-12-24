package com.workshop.inventory.client;

import com.workshop.grpc.common.retry.JitteredExponentialBackoff;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Creates independent jittered retry state for each resolver or shard stream reconnect loop.
 */
public final class ReconnectBackoffFactory {

    private final Duration initialDelay;
    private final Duration maximumDelay;
    private final double jitterFraction;
    private final int retryBudget;

    /**
     * Creates the factory from validated client retry settings.
     *
     * @param initialDelay first retry delay
     * @param maximumDelay retry delay cap
     * @param jitterFraction symmetric randomization range
     * @param retryBudget number of exponential retry steps
     */
    public ReconnectBackoffFactory(
            final Duration initialDelay,
            final Duration maximumDelay,
            final double jitterFraction,
            final int retryBudget) {
        this.initialDelay = validateDelay(initialDelay, "initialDelay");
        this.maximumDelay = validateDelay(maximumDelay, "maximumDelay");
        validateMaximum(initialDelay, maximumDelay);
        validateJitter(jitterFraction);
        validateBudget(retryBudget);
        this.jitterFraction = jitterFraction;
        this.retryBudget = retryBudget;
    }

    private static Duration validateDelay(final Duration delay, final String name) {
        Objects.requireNonNull(delay, name + " must not be null");
        if (delay.isNegative() || delay.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return delay;
    }

    private static void validateMaximum(final Duration initial, final Duration maximum) {
        if (maximum.compareTo(initial) < 0) {
            throw new IllegalArgumentException("maximumDelay must be at least initialDelay");
        }
    }

    private static void validateJitter(final double jitter) {
        if (!Double.isFinite(jitter) || jitter < 0.0 || jitter > 1.0) {
            throw new IllegalArgumentException("jitterFraction must be in [0, 1]");
        }
    }

    private static void validateBudget(final int budget) {
        if (budget <= 0) {
            throw new IllegalArgumentException("retryBudget must be positive");
        }
    }

    /**
     * Creates a fresh, independently advancing retry policy.
     *
     * @return reconnect backoff policy
     */
    public JitteredExponentialBackoff create() {
        return new JitteredExponentialBackoff(
                initialDelay,
                maximumDelay,
                jitterFraction,
                retryBudget,
                () -> ThreadLocalRandom.current().nextDouble());
    }
}