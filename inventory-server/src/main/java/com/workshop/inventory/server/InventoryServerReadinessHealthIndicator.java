package com.workshop.inventory.server;

import com.workshop.inventory.server.grpc.InventoryGrpcServerLifecycle;
import com.workshop.inventory.server.registration.RegistryRegistrationLifecycle;
import java.util.Objects;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Reports shard readiness only while its gRPC server and registry heartbeat lifecycle are active.
 *
 * <p>Registration becomes not-ready before it drains admitted mutations, allowing Kubernetes to stop routing
 * new work while the explicit gRPC lifecycle completes bounded shutdown. The immutable dependencies expose
 * atomic lifecycle state, so concurrent Actuator probes are safe.</p>
 */
@Component("grpcLifecycle")
public final class InventoryServerReadinessHealthIndicator implements HealthIndicator {

    private final InventoryGrpcServerLifecycle server;
    private final RegistryRegistrationLifecycle registration;

    /**
     * Creates the inventory shard readiness contributor.
     *
     * @param server inventory gRPC listener lifecycle
     * @param registration registry heartbeat and drain lifecycle
     */
    public InventoryServerReadinessHealthIndicator(
            final InventoryGrpcServerLifecycle server,
            final RegistryRegistrationLifecycle registration) {
        this.server = Objects.requireNonNull(server, "server must not be null");
        this.registration = Objects.requireNonNull(registration, "registration must not be null");
    }

    /**
     * Reads current lifecycle state and returns down if the listener is stopped or draining has begun.
     *
     * @return an up result only while the gRPC server is running and remains registered; safe for concurrent probes
     */
    @Override
    public Health health() {
        final boolean serverRunning = server.isRunning();
        final boolean registered = serverRunning && registration.isRunning();
        final Health.Builder builder = registered ? Health.up() : Health.down();
        final String registrationState = registered ? "active" : "draining-or-stopped";
        return builder
                .withDetail("grpcServer", serverRunning ? "running" : "stopped")
                .withDetail("registryRegistration", registrationState)
                .build();
    }
}