package com.workshop.inventory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.workshop.grpc.inventory.proto.ProductRecord;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class InventoryDashboardControllerTest {

    @Test
    void servesDashboardAndPublishesNamedSnapshotEvents() {
        final InventorySnapshotFeed feed = new InventorySnapshotFeed();
        final InventoryDashboardController controller = new InventoryDashboardController(feed);
        assertEquals("dashboard", controller.dashboard());

        final SseEmitter emitter = controller.inventoryEvents();
        assertNotNull(emitter);
        feed.publish(ProductRecord.newBuilder()
                .setSku("SKU-HTML")
                .setName("<widget>")
                .setAvailable(3)
                .setVersion(1L)
                .setServedByPod("inventory-0")
                .build());
        emitter.complete();
        feed.publish(ProductRecord.newBuilder()
                .setSku("SKU-HTML")
                .setName("Widget")
                .setAvailable(2)
                .setVersion(2L)
                .setServedByPod("inventory-0")
                .build());
    }
}