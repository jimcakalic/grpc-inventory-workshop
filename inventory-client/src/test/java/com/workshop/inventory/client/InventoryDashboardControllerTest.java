package com.workshop.inventory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

import com.workshop.grpc.inventory.proto.ProductRecord;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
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

    @Test
    void streamsNamedSnapshotWithEscapedHtmlOverHttp() throws Exception {
        final InventorySnapshotFeed feed = new InventorySnapshotFeed();
        feed.publish(ProductRecord.newBuilder()
                .setSku("<SKU&>")
                .setName("<widget & gear>")
                .setAvailable(3)
                .setVersion(7L)
                .setServedByPod("pod<&>")
                .build());
        final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new InventoryDashboardController(feed)).build();

        final MvcResult result = mockMvc.perform(get("/events/inventory"))
                .andExpect(request().asyncStarted())
                .andReturn();
        try {
            assertTrue(result.getResponse().getContentType().startsWith(MediaType.TEXT_EVENT_STREAM_VALUE));
            final String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertTrue(body.contains("event:snapshot\n"));
            assertTrue(body.contains("&lt;SKU&amp;&gt;"));
            assertTrue(body.contains("&lt;widget &amp; gear&gt;"));
            assertTrue(body.contains("pod&lt;&amp;&gt;"));
            assertTrue(body.contains("available: 3"));
            assertTrue(body.contains("version: 7"));
        } finally {
            result.getRequest().getAsyncContext().complete();
        }
    }
}