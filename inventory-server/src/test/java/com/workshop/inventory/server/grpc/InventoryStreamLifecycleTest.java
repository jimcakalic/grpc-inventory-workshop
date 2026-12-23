package com.workshop.inventory.server.grpc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import io.grpc.Status;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class InventoryStreamLifecycleTest {

    @Test
    void recordsOnlyTheFirstTerminalCallback() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        final InventoryRpcMetrics metrics = new InventoryRpcMetrics(registry, "inventory-0");
        final InventoryStreamLifecycle lifecycle = new InventoryStreamLifecycle("StreamOrders", metrics);

        assertFalse(lifecycle.isTerminated());
        assertTrue(lifecycle.finish(Status.Code.OK));
        assertTrue(lifecycle.isTerminated());
        assertFalse(lifecycle.finish(Status.Code.UNAVAILABLE));
        assertNull(registry.find("workshop.inventory.grpc.failures").counter());
    }
}