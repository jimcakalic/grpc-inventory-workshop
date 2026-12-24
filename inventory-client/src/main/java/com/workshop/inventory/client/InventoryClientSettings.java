package com.workshop.inventory.client;

/**
 * Validated immutable settings for discovery targets, shard sessions, and session reconnection.
 *
 * @param serviceName registry service authority
 * @param instanceIdPrefix registered pod id prefix
 * @param totalShards cluster partition count
 * @param reconnectDelay reconnect delay in milliseconds
 * @param maxInFlight maximum number of correlated requests awaiting responses
 * @param timeoutMillis default frame deadline in milliseconds
 * @param capMillis upper bound for jittered reconnect delay
 * @param jitterFraction symmetric retry jitter fraction
 * @param retryBudget exponential retry steps before the cap
 */
public record InventoryClientSettings(
        String serviceName,
        String instanceIdPrefix,
        int totalShards,
        long reconnectDelay,
        int maxInFlight,
        long timeoutMillis,
        long capMillis,
        double jitterFraction,
        int retryBudget) {

    /**
     * Creates settings with production-safe defaults for bounded multiplexing and reconnect pacing.
     *
     * @param serviceName registry service authority
     * @param instanceIdPrefix registered pod id prefix
     * @param totalShards cluster partition count
     * @param reconnectDelay reconnect delay in milliseconds
     */
    public InventoryClientSettings(
            final String serviceName,
            final String instanceIdPrefix,
            final int totalShards,
            final long reconnectDelay) {
        this(serviceName, instanceIdPrefix, totalShards, reconnectDelay, 1024, 10_000, 30_000, 0.2, 8);
    }

    /** Validates service discovery, bounded multiplexing, and retry settings. */
    public InventoryClientSettings {
        requireText(serviceName, "serviceName");
        requireText(instanceIdPrefix, "instanceIdPrefix");
        if (totalShards <= 0) {
            throw new IllegalArgumentException("totalShards must be positive");
        }
        if (reconnectDelay <= 0) {
            throw new IllegalArgumentException("reconnectDelay must be positive");
        }
        if (maxInFlight <= 0 || timeoutMillis <= 0 || capMillis < reconnectDelay) {
            throw new IllegalArgumentException("in-flight capacity and timeout must be positive, and reconnect cap must not be smaller");
        }
        if (!Double.isFinite(jitterFraction) || jitterFraction < 0.0 || jitterFraction > 1.0) {
            throw new IllegalArgumentException("jitterFraction must be in [0, 1]");
        }
        if (retryBudget <= 0) {
            throw new IllegalArgumentException("retryBudget must be positive");
        }
    }

    private static void requireText(final String value, final String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
    }
}