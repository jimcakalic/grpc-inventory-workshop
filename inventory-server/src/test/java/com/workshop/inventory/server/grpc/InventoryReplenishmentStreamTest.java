package com.workshop.inventory.server.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.workshop.grpc.inventory.proto.ReplenishItem;
import com.workshop.grpc.inventory.proto.ReplenishSummary;
import com.workshop.inventory.server.domain.IdempotencyTracker;
import com.workshop.inventory.server.domain.InMemoryInventoryStore;
import com.workshop.inventory.server.domain.InventoryStore;
import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import com.workshop.inventory.server.registration.ShardIdentity;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import io.grpc.testing.StreamRecorder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class InventoryReplenishmentStreamTest {

    @Test
    void ignoresEventsAfterTerminationAndDeduplicatesUnits() throws Exception {
        final Fixture fixture = new Fixture();
        final StreamRecorder<ReplenishSummary> summary = StreamRecorder.create();
        final StreamObserver<ReplenishItem> requests = fixture.replenisher().open(summary);
        final ReplenishItem item = ReplenishItem.newBuilder()
                .setSku("SKU-REPLENISH")
                .setQuantity(5)
                .setIdempotencyKey("once")
                .build();

        requests.onNext(item);
        requests.onNext(item);
        requests.onCompleted();
        requests.onNext(item);
        requests.onCompleted();

        assertTrue(summary.awaitCompletion(2, TimeUnit.SECONDS));
        assertEquals(2, summary.getValues().getFirst().getItemsProcessed());
        assertEquals(5, summary.getValues().getFirst().getTotalUnitsAdded());
        assertEquals(5, fixture.store().inspect("SKU-REPLENISH").orElseThrow().availableQuantity());
    }

    @Test
    void reportsRejectedCommandsAndBatchUnitOverflow() throws Exception {
        final Fixture fixture = new Fixture();
        final StreamRecorder<ReplenishSummary> rejected = StreamRecorder.create();
        final StreamObserver<ReplenishItem> rejectedRequests = fixture.replenisher().open(rejected);
        rejectedRequests.onNext(ReplenishItem.newBuilder()
                .setSku("SKU-REJECTED")
                .setQuantity(1)
                .setIdempotencyKey("")
                .build());
        rejectedRequests.onNext(ReplenishItem.newBuilder()
                .setSku("SKU-IGNORED")
                .setQuantity(1)
                .setIdempotencyKey("ignored")
                .build());
        rejectedRequests.onError(Status.UNAVAILABLE.asRuntimeException());
        assertTrue(rejected.awaitCompletion(2, TimeUnit.SECONDS));
        assertEquals(Status.Code.INVALID_ARGUMENT,
                Status.fromThrowable(rejected.getError()).getCode());

        final StreamRecorder<ReplenishSummary> overflow = StreamRecorder.create();
        final StreamObserver<ReplenishItem> overflowRequests = fixture.replenisher().open(overflow);
        overflowRequests.onNext(item("SKU-MAX", Integer.MAX_VALUE, "max"));
        overflowRequests.onNext(item("SKU-OVERFLOW", 1, "overflow"));
        overflowRequests.onCompleted();
        assertTrue(overflow.awaitCompletion(2, TimeUnit.SECONDS));
        assertEquals(Status.Code.OUT_OF_RANGE, Status.fromThrowable(overflow.getError()).getCode());
    }

    private static ReplenishItem item(final String sku, final int quantity, final String key) {
        return ReplenishItem.newBuilder().setSku(sku).setQuantity(quantity).setIdempotencyKey(key).build();
    }

    private static final class Fixture {

        private final InventoryStore store;
        private final InventoryReplenishmentStream replenisher;

        private Fixture() {
            final Clock clock = Clock.systemUTC();
            store = new InMemoryInventoryStore(new IdempotencyTracker(Duration.ofMinutes(5), clock), clock);
            final ShardIdentity identity = new ShardIdentity("inventory-0", "inventory", 0, 3, "localhost", 9091);
            final InventoryRpcMetrics metrics = new InventoryRpcMetrics(new SimpleMeterRegistry(), identity.instanceId());
            final InventoryProductMapper productMapper = new InventoryProductMapper(identity);
            final InventoryMutationDispatcher dispatcher = new InventoryMutationDispatcher(
                    store, productMapper, new InventoryMutationOutcomeMapper(productMapper), metrics);
            replenisher = new InventoryReplenishmentStream(dispatcher, metrics, identity);
        }

        private InventoryStore store() {
            return store;
        }

        private InventoryReplenishmentStream replenisher() {
            return replenisher;
        }
    }
}