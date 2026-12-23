package com.workshop.inventory.client;

import com.workshop.grpc.inventory.proto.ProductRecord;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/**
 * Fans out the latest version of each pod/SKU product snapshot to active dashboard subscriptions.
 */
@Component
public final class InventorySnapshotFeed {

    private final ConcurrentMap<ProductKey, ProductRecord> latestSnapshots;
    private final ConcurrentMap<Long, Consumer<ProductRecord>> subscribers;
    private final AtomicLong nextSubscriberId;

    /**
     * Creates a thread-safe in-memory feed for client dashboard subscribers.
     */
    public InventorySnapshotFeed() {
        this.latestSnapshots = new ConcurrentHashMap<>();
        this.subscribers = new ConcurrentHashMap<>();
        this.nextSubscriberId = new AtomicLong();
    }

    /**
     * Registers a consumer and replays snapshots already observed from inventory shards.
     *
     * @param snapshotConsumer subscriber callback
     * @return closeable subscription that removes the callback
     */
    public Subscription subscribe(final Consumer<ProductRecord> snapshotConsumer) {
        Objects.requireNonNull(snapshotConsumer, "snapshotConsumer must not be null");
        final long subscriberId = nextSubscriberId.incrementAndGet();
        subscribers.put(subscriberId, snapshotConsumer);
        latestSnapshots.values().forEach(snapshotConsumer);
        return new Subscription(subscriberId);
    }

    /**
     * Publishes a new snapshot only when its product version advances.
     *
     * @param snapshot product memento streamed from an inventory shard
     */
    public void publish(final ProductRecord snapshot) {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        if (snapshot.getSku().isBlank() || snapshot.getServedByPod().isBlank()) {
            throw new IllegalArgumentException("snapshot must include SKU and serving pod");
        }
        final ProductKey key = new ProductKey(snapshot.getServedByPod(), snapshot.getSku());
        final AtomicReference<ProductRecord> changedSnapshot = new AtomicReference<>();
        latestSnapshots.compute(key, (productKey, previous) -> {
            final ProductRecord current;
            if (previous == null || snapshot.getVersion() > previous.getVersion()) {
                changedSnapshot.set(snapshot);
                current = snapshot;
            } else {
                current = previous;
            }
            return current;
        });
        final ProductRecord changed = changedSnapshot.get();
        if (changed != null) {
            subscribers.forEach((subscriberId, subscriber) -> notifySubscriber(subscriberId, subscriber, changed));
        }
    }

    private void notifySubscriber(
            final long subscriberId,
            final Consumer<ProductRecord> subscriber,
            final ProductRecord snapshot) {
        try {
            subscriber.accept(snapshot);
        } catch (IllegalStateException | IllegalArgumentException exception) {
            subscribers.remove(subscriberId, subscriber);
        }
    }

    /**
     * Removes one subscriber exactly once when its SSE connection terminates.
     */
    public final class Subscription implements AutoCloseable {

        private final long subscriberId;
        private final AtomicBoolean closed;

        private Subscription(final long subscriberId) {
            this.subscriberId = subscriberId;
            this.closed = new AtomicBoolean();
        }

        /**
         * Removes this callback from the live feed.
         */
        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                subscribers.remove(subscriberId);
            }
        }
    }

    private record ProductKey(String podId, String sku) {
    }
}