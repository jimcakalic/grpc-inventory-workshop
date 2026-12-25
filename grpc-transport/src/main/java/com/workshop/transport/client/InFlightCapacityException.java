package com.workshop.transport.client;

/** Indicates fail-fast rejection because the configured number of in-flight frames is already reached. */
public class InFlightCapacityException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the capacity failure for a configured in-flight limit.
     *
     * @param maximum maximum admitted request count
     */
    public InFlightCapacityException(final int maximum) {
        super("Maximum in-flight request capacity reached: " + requireMaximum(maximum));
    }

    private static int requireMaximum(final int maximum) {
        if (maximum <= 0) {
            throw new IllegalArgumentException("maximum must be positive");
        }
        return maximum;
    }
}