package com.workshop.grpc.common.retry;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.DoubleSupplier;

/**
 * Produces capped exponential retry delays with bounded symmetric jitter.
 *
 * <p>Each instance belongs to one reconnect loop and is safe for concurrent callback access. Its retry budget limits
 * exponential growth; after the budget is consumed, retries continue at the configured cap so a long outage does not
 * permanently disable reconnection. Call {@link #reset()} after meaningful successful stream activity.</p>
 */
public final class JitteredExponentialBackoff {

    private final long initialNanos;
    private final long maximumNanos;
    private final double jitterFraction;
    private final int retryBudget;
    private final DoubleSupplier randomValue;
    private final ReentrantLock stateLock;
    private int retryCount;

    /**
     * Creates a retry policy with bounded exponential growth and an injected normalized jitter source.
     *
     * @param initialDelay first retry delay, greater than zero
     * @param maximumDelay upper bound after jitter
     * @param jitterFraction symmetric jitter fraction in the inclusive range zero to one
     * @param retryBudget number of exponential retry steps before using the cap
     * @param randomValue supplier returning values in the inclusive range zero to one
     */
    public JitteredExponentialBackoff(
            final Duration initialDelay,
            final Duration maximumDelay,
            final double jitterFraction,
            final int retryBudget,
            final DoubleSupplier randomValue) {
        this.initialNanos = positiveNanos(initialDelay, "initialDelay");
        this.maximumNanos = positiveNanos(maximumDelay, "maximumDelay");
        validateMaximum(initialNanos, maximumNanos);
        this.jitterFraction = validateJitter(jitterFraction);
        this.retryBudget = validateRetryBudget(retryBudget);
        this.randomValue = Objects.requireNonNull(randomValue, "randomValue must not be null");
        this.stateLock = new ReentrantLock();
    }

    private static long positiveNanos(final Duration delay, final String name) {
        Objects.requireNonNull(delay, name + " must not be null");
        if (delay.isNegative() || delay.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        try {
            return delay.toNanos();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(name + " must fit in nanoseconds", exception);
        }
    }

    private static void validateMaximum(final long initialNanos, final long maximumNanos) {
        if (maximumNanos < initialNanos) {
            throw new IllegalArgumentException("maximumDelay must be at least initialDelay");
        }
    }

    private static double validateJitter(final double jitterFraction) {
        if (!Double.isFinite(jitterFraction) || jitterFraction < 0.0 || jitterFraction > 1.0) {
            throw new IllegalArgumentException("jitterFraction must be in [0, 1]");
        }
        return jitterFraction;
    }

    private static int validateRetryBudget(final int retryBudget) {
        if (retryBudget <= 0) {
            throw new IllegalArgumentException("retryBudget must be positive");
        }
        return retryBudget;
    }

    /**
     * Returns the next delay, advancing this loop's bounded consecutive-failure budget.
     *
     * @return randomized delay no greater than the configured cap
     * @throws IllegalStateException if the injected random source returns a value outside zero to one
     */
    public Duration nextDelay() {
        stateLock.lock();
        try {
            final double sample = randomValue.getAsDouble();
            if (!Double.isFinite(sample) || sample < 0.0 || sample > 1.0) {
                throw new IllegalStateException("randomValue must return a value in [0, 1]");
            }
            final double exponential = initialNanos * Math.pow(2.0, Math.min(retryCount, retryBudget));
            final double capped = retryCount >= retryBudget ? maximumNanos : Math.min(maximumNanos, exponential);
            final double jitterMultiplier = 1.0 - jitterFraction + (2.0 * jitterFraction * sample);
            final long jitteredNanos = (long) Math.min(maximumNanos, Math.max(1.0, capped * jitterMultiplier));
            if (retryCount < retryBudget) {
                retryCount++;
            }
            return Duration.ofNanos(jitteredNanos);
        } finally {
            stateLock.unlock();
        }
    }

    /**
     * Resets the exponential retry budget after a successful stream event.
     */
    public void reset() {
        stateLock.lock();
        try {
            retryCount = 0;
        } finally {
            stateLock.unlock();
        }
    }
}