package com.workshop.inventory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.workshop.grpc.inventory.proto.ProductRecord;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class InventorySnapshotFeedTest {

    @Test
    void publishesOnlyAdvancingVersionsAndReplaysLatestSnapshots() {
        final InventorySnapshotFeed feed = new InventorySnapshotFeed();
        final List<ProductRecord> firstSubscriber = new ArrayList<>();
        final InventorySnapshotFeed.Subscription subscription = feed.subscribe(firstSubscriber::add);
        final ProductRecord first = product("inventory-0", "SKU-A", 1L, 8);
        feed.publish(first);
        feed.publish(first);
        feed.publish(product("inventory-0", "SKU-A", 0L, 10));
        assertEquals(List.of(first), firstSubscriber);

        final List<ProductRecord> replayed = new ArrayList<>();
        final InventorySnapshotFeed.Subscription secondSubscription = feed.subscribe(replayed::add);
        assertEquals(List.of(first), replayed);
        final ProductRecord updated = product("inventory-0", "SKU-A", 2L, 6);
        feed.publish(updated);
        assertEquals(List.of(first, updated), firstSubscriber);
        assertEquals(List.of(first, updated), replayed);

        subscription.close();
        subscription.close();
        feed.publish(product("inventory-0", "SKU-A", 3L, 4));
        assertEquals(2, firstSubscriber.size());
        assertEquals(3L, replayed.getLast().getVersion());
        secondSubscription.close();
    }

    @Test
    void rejectsInvalidSubscriptionsAndSnapshotsAndRemovesFailingConsumers() {
        final InventorySnapshotFeed feed = new InventorySnapshotFeed();
        assertThrows(NullPointerException.class, () -> feed.subscribe(null));
        assertThrows(NullPointerException.class, () -> feed.publish(null));
        assertThrows(IllegalArgumentException.class, () -> feed.publish(ProductRecord.getDefaultInstance()));
        assertThrows(IllegalArgumentException.class, () -> feed.publish(ProductRecord.newBuilder()
                .setSku("SKU-POD-MISSING")
                .build()));

        final InventorySnapshotFeed.Subscription failed = feed.subscribe(snapshot -> {
            throw new IllegalStateException("subscriber ended");
        });
        feed.publish(product("inventory-1", "SKU-B", 1L, 1));
        failed.close();
    }

    private static ProductRecord product(
            final String pod,
            final String sku,
            final long version,
            final int available) {
        return ProductRecord.newBuilder()
                .setServedByPod(pod)
                .setSku(sku)
                .setName("Widget")
                .setVersion(version)
                .setAvailable(available)
                .build();
    }
}