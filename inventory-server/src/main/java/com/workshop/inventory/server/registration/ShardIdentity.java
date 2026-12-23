package com.workshop.inventory.server.registration;

/**
 * Immutable identity memento announced to the {@code registry} service on heartbeat frames.
 *
 * @param instanceId unique registry instance identifier
 * @param serviceName logical service registered with discovery
 * @param shardId zero-based shard partition identifier
 * @param totalShards positive shard count
 * @param host reachable hostname or IP address
 * @param port listening gRPC port in the range 1..65535
 */
public record ShardIdentity(String instanceId, String serviceName, int shardId, int totalShards, String host, int port) {

    /** Validates shard network identity invariants. */
    public ShardIdentity {
        if (instanceId == null || instanceId.isBlank()) {
            throw new IllegalArgumentException("instanceId must not be blank");
        }
        if (serviceName == null || serviceName.isBlank()) {
            throw new IllegalArgumentException("serviceName must not be blank");
        }
        if (shardId < 0 || totalShards <= 0 || shardId >= totalShards) {
            throw new IllegalArgumentException("shardId must be in [0, totalShards)");
        }
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("host must not be blank");
        }
        if (port <= 0 || port > 65_535) {
            throw new IllegalArgumentException("port must be between 1 and 65535");
        }
    }
}
