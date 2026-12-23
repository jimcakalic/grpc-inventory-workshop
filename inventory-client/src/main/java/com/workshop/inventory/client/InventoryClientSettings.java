package com.workshop.inventory.client;

/**
 * Validated immutable settings for discovery targets, shard sessions, and session reconnection.
 *
 * @param serviceName registry service authority
 * @param instanceIdPrefix registered pod id prefix
 * @param totalShards cluster partition count
 * @param reconnectDelay reconnect delay in milliseconds
 */
public record InventoryClientSettings(
        String serviceName,
        String instanceIdPrefix,
        int totalShards,
        long reconnectDelay) {

    /** Validates service discovery and shard routing settings. */
    public InventoryClientSettings {
        requireText(serviceName, "serviceName");
        requireText(instanceIdPrefix, "instanceIdPrefix");
        if (totalShards <= 0) {
            throw new IllegalArgumentException("totalShards must be positive");
        }
        if (reconnectDelay <= 0) {
            throw new IllegalArgumentException("reconnectDelay must be positive");
        }
    }

    private static void requireText(final String value, final String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
    }
}