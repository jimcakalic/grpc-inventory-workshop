package com.workshop.transport.client;

import java.time.Duration;
import java.util.Objects;

/** Indicates that a correlated gRPC frame did not receive a response before its deadline. */
public class FrameTimeoutException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates a timeout failure carrying the request key and configured deadline.
     *
     * @param correlationId expired request key
     * @param timeout configured frame timeout
     */
    public FrameTimeoutException(final String correlationId, final Duration timeout) {
        super("Frame " + requireCorrelationId(correlationId) + " exceeded its " + requireTimeout(timeout) + " deadline");
    }

    private static String requireCorrelationId(final String correlationId) {
        if (correlationId == null || correlationId.isBlank()) {
            throw new IllegalArgumentException("correlationId must not be blank");
        }
        return correlationId;
    }

    private static Duration requireTimeout(final Duration timeout) {
        Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        return timeout;
    }
}