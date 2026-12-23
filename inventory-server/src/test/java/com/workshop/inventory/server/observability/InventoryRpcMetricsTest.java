package com.workshop.inventory.server.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.grpc.Status;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class InventoryRpcMetricsTest {

    @Test
    void recordsRequestsStreamsRetriesAndTerminalStatuses() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        final InventoryRpcMetrics metrics = new InventoryRpcMetrics(registry, "inventory-0");
        final InventoryRpcMetrics.Measurement streaming = metrics.begin("StreamOrders", true);
        assertEquals(1.0, registry.get("workshop.inventory.grpc.active.streams").gauge().value());
        metrics.finish(streaming, Status.Code.ABORTED);
        metrics.finish(streaming, Status.Code.ABORTED);
        assertEquals(0.0, registry.get("workshop.inventory.grpc.active.streams").gauge().value());
        assertEquals(1.0, registry.get("workshop.inventory.grpc.failures")
                .tag("status", "ABORTED")
                .counter()
                .count());

        final InventoryRpcMetrics.Measurement unary = metrics.begin("CreateProduct", false);
        metrics.finish(unary, Status.Code.UNAVAILABLE);
        metrics.recordRetry();
        assertEquals(1.0, registry.get("workshop.inventory.grpc.failures")
                .tag("status", "UNAVAILABLE")
                .counter()
                .count());
        assertEquals(1.0, registry.get("workshop.inventory.grpc.retries").counter().count());
        assertEquals(1.0, registry.get("workshop.inventory.grpc.requests").tag("rpc", "CreateProduct")
                .counter()
                .count());
        assertEquals(1L, registry.get("workshop.inventory.grpc.rpc.duration")
                .tag("rpc", "CreateProduct")
                .timer()
                .count());
    }

    @Test
    void validatesMetricInputs() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        assertThrows(NullPointerException.class, () -> new InventoryRpcMetrics(null, "pod"));
        assertThrows(IllegalArgumentException.class, () -> new InventoryRpcMetrics(registry, null));
        assertThrows(IllegalArgumentException.class, () -> new InventoryRpcMetrics(registry, " "));
        final InventoryRpcMetrics metrics = new InventoryRpcMetrics(registry, "pod");
        assertThrows(IllegalArgumentException.class, () -> metrics.begin(null, false));
        assertThrows(IllegalArgumentException.class, () -> metrics.begin(" ", false));
        assertThrows(NullPointerException.class, () -> metrics.finish(null, Status.Code.OK));
        final InventoryRpcMetrics.Measurement measurement = metrics.begin("List", true);
        assertThrows(NullPointerException.class, () -> metrics.finish(measurement, null));
        metrics.finish(measurement, Status.Code.OK);
    }
}