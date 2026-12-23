package com.workshop.grpc.registry;

import com.workshop.grpc.registry.proto.RegistrationRequest;
import com.workshop.grpc.registry.proto.ServiceEndpoint;
import java.time.Instant;
import java.util.Objects;

/**
 * Immutable memento representing a single registered backend server instance and its last
 * heartbeat timestamp.
 *
 * @param instanceId      unique pod or process identifier
 * @param serviceName     logical cluster name
 * @param host            reachable IP address or hostname
 * @param port            gRPC server port
 * @param shardId         zero-based partition index
 * @param totalShards     total partition count in the cluster
 * @param lastHeartbeatAt instant of most recent heartbeat reception
 */
public record RegisteredEndpoint(
        String instanceId,
        String serviceName,
        String host,
        int port,
        int shardId,
        int totalShards,
        Instant lastHeartbeatAt) {

    /**
     * Validates non-null and positive boundary invariants.
     */
    public RegisteredEndpoint {
        if (instanceId == null || instanceId.isBlank()) {
            throw new IllegalArgumentException("instanceId must not be blank");
        }
        if (serviceName == null || serviceName.isBlank()) {
            throw new IllegalArgumentException("serviceName must not be blank");
        }
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("host must not be blank");
        }
        if (port <= 0) {
            throw new IllegalArgumentException("port must be positive");
        }
        if (shardId < 0 || totalShards <= 0 || shardId >= totalShards) {
            throw new IllegalArgumentException("shardId must fall within [0, totalShards)");
        }
        Objects.requireNonNull(lastHeartbeatAt, "lastHeartbeatAt must not be null");
    }

    /**
     * Creates a {@link RegisteredEndpoint} memento from an incoming {@link RegistrationRequest}.
     *
     * @param request   registration heartbeat message
     * @param timestamp current clock instant
     * @return immutable endpoint record
     */
    public static RegisteredEndpoint fromRegistration(
            final RegistrationRequest request,
            final Instant timestamp) {
        Objects.requireNonNull(request, "request must not be null");
        return new RegisteredEndpoint(
                request.getInstanceId(),
                request.getServiceName(),
                request.getHost(),
                request.getPort(),
                request.getShardId(),
                request.getTotalShards(),
                timestamp);
    }

    /**
     * Converts this domain memento into its Protobuf wire representation.
     *
     * @return Protobuf {@link ServiceEndpoint}
     */
    public ServiceEndpoint toProto() {
        return ServiceEndpoint.newBuilder()
                .setInstanceId(instanceId)
                .setHost(host)
                .setPort(port)
                .setShardId(shardId)
                .setTotalShards(totalShards)
                .build();
    }
}
