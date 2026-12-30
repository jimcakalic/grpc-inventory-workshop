package com.workshop.inventory.client;

import java.util.Objects;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Reports dashboard readiness only after its discovered gRPC sessions and snapshot polling lifecycle start.
 *
 * <p>Readiness is checked concurrently by Actuator and becomes down as either lifecycle begins stopping. Both
 * collaborators expose thread-safe lifecycle state.</p>
 */
@Component("grpcLifecycle")
public final class InventoryClientReadinessHealthIndicator implements HealthIndicator {

    private final InventoryClientTransportLifecycle transport;
    private final InventorySnapshotPollingLifecycle polling;

    /**
     * Creates the client readiness contributor.
     *
     * @param transport discovered inventory session lifecycle
     * @param polling dashboard snapshot polling lifecycle
     */
    public InventoryClientReadinessHealthIndicator(
            final InventoryClientTransportLifecycle transport,
            final InventorySnapshotPollingLifecycle polling) {
        this.transport = Objects.requireNonNull(transport, "transport must not be null");
        this.polling = Objects.requireNonNull(polling, "polling must not be null");
    }

    /**
     * Reads lifecycle state and returns down until both the discovered gRPC sessions and dashboard polling are active.
     *
     * @return readiness health for the dashboard's gRPC and polling dependencies; safe for concurrent probes
     */
    @Override
    public Health health() {
        final boolean transportRunning = transport.isRunning();
        final boolean pollingRunning = transportRunning && polling.isRunning();
        final Health.Builder builder = pollingRunning ? Health.up() : Health.down();
        return builder
                .withDetail("grpcTransport", transportRunning ? "running" : "stopped")
                .withDetail("snapshotPolling", pollingRunning ? "active" : "stopped")
                .build();
    }
}