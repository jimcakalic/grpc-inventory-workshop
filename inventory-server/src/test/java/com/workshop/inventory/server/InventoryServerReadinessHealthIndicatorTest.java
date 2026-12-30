package com.workshop.inventory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.workshop.inventory.server.grpc.InventoryGrpcServerLifecycle;
import com.workshop.inventory.server.registration.RegistryRegistrationLifecycle;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;

/** Verifies readiness drops for an inactive server and at the beginning of registry draining. */
class InventoryServerReadinessHealthIndicatorTest {

    @Test
    void reportsStoppedDrainingAndReadyStates() {
        final InventoryGrpcServerLifecycle server = mock(InventoryGrpcServerLifecycle.class);
        final RegistryRegistrationLifecycle registration = mock(RegistryRegistrationLifecycle.class);
        final InventoryServerReadinessHealthIndicator indicator =
                new InventoryServerReadinessHealthIndicator(server, registration);

        when(server.isRunning()).thenReturn(false);
        assertEquals(Status.DOWN, indicator.health().getStatus());
        verify(registration, never()).isRunning();

        when(server.isRunning()).thenReturn(true);
        when(registration.isRunning()).thenReturn(false);
        assertEquals(Status.DOWN, indicator.health().getStatus());
        assertEquals("draining-or-stopped", indicator.health().getDetails().get("registryRegistration"));

        when(registration.isRunning()).thenReturn(true);
        assertEquals(Status.UP, indicator.health().getStatus());
        assertEquals("active", indicator.health().getDetails().get("registryRegistration"));
    }
}