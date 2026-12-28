package com.workshop.grpc.registry;

import java.util.Objects;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Reports registry readiness from the lifecycle-managed gRPC listener rather than HTTP availability alone.
 *
 * <p>The indicator is safe for concurrent Actuator probes and becomes down as soon as Spring begins stopping
 * the registry transport.</p>
 */
@Component("grpcLifecycle")
public final class RegistryReadinessHealthIndicator implements HealthIndicator {

    private final RegistryGrpcServerLifecycle lifecycle;

    /**
     * Creates the registry readiness contributor.
     *
     * @param lifecycle explicit gRPC server lifecycle
     */
    public RegistryReadinessHealthIndicator(final RegistryGrpcServerLifecycle lifecycle) {
        this.lifecycle = Objects.requireNonNull(lifecycle, "lifecycle must not be null");
    }

    /**
     * Reads the atomic gRPC lifecycle state to determine registry readiness.
     *
     * @return up while the gRPC listener is accepting connections, otherwise down; safe for concurrent probes
     */
    @Override
    public Health health() {
        final boolean running = lifecycle.isRunning();
        final Health.Builder builder = running ? Health.up() : Health.down();
        final String state = running ? "running" : "stopped";
        return builder.withDetail("grpcServer", state).build();
    }
}