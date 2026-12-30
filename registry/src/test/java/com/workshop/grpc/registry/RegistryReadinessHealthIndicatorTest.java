package com.workshop.grpc.registry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;

/** Verifies that registry readiness follows the explicit gRPC server lifecycle. */
class RegistryReadinessHealthIndicatorTest {

    @Test
    void reportsRunningAndStoppedListenerStates() {
        final RegistryGrpcServerLifecycle lifecycle = mock(RegistryGrpcServerLifecycle.class);
        final RegistryReadinessHealthIndicator indicator = new RegistryReadinessHealthIndicator(lifecycle);

        when(lifecycle.isRunning()).thenReturn(true);
        assertEquals(Status.UP, indicator.health().getStatus());
        assertEquals("running", indicator.health().getDetails().get("grpcServer"));

        when(lifecycle.isRunning()).thenReturn(false);
        assertEquals(Status.DOWN, indicator.health().getStatus());
        assertEquals("stopped", indicator.health().getDetails().get("grpcServer"));
    }
}