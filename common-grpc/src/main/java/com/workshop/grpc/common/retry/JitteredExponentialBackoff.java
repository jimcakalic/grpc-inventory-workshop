package com.workshop.grpc.common.retry;

import java.time.Duration;
import java.util.function.DoubleSupplier;

/**
 * Produces capped exponential retry delays with bounded symmetric jitter.
 *
 * <p>Each instance belongs to one reconnect loop and is safe for concurrent callback access. Its retry budget limits
 * exponential growth; after the budget is consumed, retries continue at the configured cap so a long outage does not
 * permanently disable reconnection. Call {@link #reset()} after meaningful successful stream activity.</p>
 */
public final class JitteredExponentialBackoff {

    private final com.workshop.transport.client.JitteredExponentialBackoff delegate;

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
        this.delegate = new com.workshop.transport.client.JitteredExponentialBackoff(
                initialDelay, maximumDelay, jitterFraction, retryBudget, randomValue);
    }

    /**
     * Returns the next delay, advancing this loop's bounded consecutive-failure budget.
     *
     * @return randomized delay no greater than the configured cap
     * @throws IllegalStateException if the injected random source returns a value outside zero to one
     */
    public Duration nextDelay() {
        return delegate.nextDelay();
    }

    /**
     * Resets the exponential retry budget after a successful stream event.
     */
    public void reset() {
        delegate.reset();
    }
}