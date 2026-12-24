package com.workshop.inventory.client.multiplex;

import java.time.Duration;

/**
 * Indicates that a correlated request remained unanswered beyond its caller-supplied deadline.
 */
public final class FrameTimeoutException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Describes the expired correlation and requested timeout.
     *
     * @param correlationId expired request correlation
     * @param timeout request timeout duration
     */
    public FrameTimeoutException(final String correlationId, final Duration timeout) {
        super("Correlated frame '" + correlationId + "' timed out after " + timeout);
    }
}