package com.workshop.inventory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;

/** Verifies client readiness includes both gRPC discovery sessions and dashboard polling. */
class InventoryClientReadinessHealthIndicatorTest {

    @Test
    void reportsStoppedTransportStoppedPollingAndReadyStates() {
        final InventoryClientTransportLifecycle transport = mock(InventoryClientTransportLifecycle.class);
        final InventorySnapshotPollingLifecycle polling = mock(InventorySnapshotPollingLifecycle.class);
        final InventoryClientReadinessHealthIndicator indicator =
                new InventoryClientReadinessHealthIndicator(transport, polling);

        when(transport.isRunning()).thenReturn(false);
        assertEquals(Status.DOWN, indicator.health().getStatus());
        verify(polling, never()).isRunning();

        when(transport.isRunning()).thenReturn(true);
        when(polling.isRunning()).thenReturn(false);
        assertEquals(Status.DOWN, indicator.health().getStatus());
        assertEquals("stopped", indicator.health().getDetails().get("snapshotPolling"));

        when(polling.isRunning()).thenReturn(true);
        assertEquals(Status.UP, indicator.health().getStatus());
        assertEquals("active", indicator.health().getDetails().get("snapshotPolling"));
    }
}