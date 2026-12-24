package com.workshop.inventory.client.multiplex;

/**
 * Indicates that a request was rejected because all configured in-flight slots are occupied.
 */
public final class InFlightCapacityException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    /**
     * Describes the configured in-flight request limit.
     *
     * @param maxInFlight configured maximum number of outstanding requests
     */
    public InFlightCapacityException(final int maxInFlight) {
        super("Maximum in-flight request capacity reached: " + maxInFlight);
    }
}