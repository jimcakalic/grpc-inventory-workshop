package com.workshop.inventory.server.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.workshop.grpc.inventory.proto.OrderCommand;
import com.workshop.grpc.inventory.proto.OrderEvent;
import com.workshop.inventory.server.domain.IdempotencyTracker;
import com.workshop.inventory.server.domain.InMemoryInventoryStore;
import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import com.workshop.inventory.server.registration.ShardIdentity;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class InventoryOrderStreamTest {

    @Test
    void ignoresCommandsAfterCompletionAndError() {
        final InventoryOrderStream stream = orderStream();
        final List<OrderEvent> events = new ArrayList<>();
        final StreamObserver<OrderCommand> completedRequests = stream.open(observer(events));
        completedRequests.onNext(OrderCommand.newBuilder().setCommandId("no-action").build());
        completedRequests.onCompleted();
        completedRequests.onNext(OrderCommand.newBuilder().setCommandId("late").build());
        completedRequests.onCompleted();
        assertEquals(1, events.size());

        final List<OrderEvent> failedEvents = new ArrayList<>();
        final StreamObserver<OrderCommand> failedRequests = stream.open(observer(failedEvents));
        failedRequests.onError(Status.UNAVAILABLE.asRuntimeException());
        failedRequests.onCompleted();
        failedRequests.onNext(OrderCommand.newBuilder().setCommandId("late-error").build());
        assertEquals(0, failedEvents.size());
    }

    private static StreamObserver<OrderEvent> observer(final List<OrderEvent> events) {
        return new StreamObserver<>() {
            @Override
            public void onNext(final OrderEvent event) {
                events.add(event);
            }

            @Override
            public void onError(final Throwable throwable) {
            }

            @Override
            public void onCompleted() {
            }
        };
    }

    private static InventoryOrderStream orderStream() {
        final Clock clock = Clock.systemUTC();
        final InMemoryInventoryStore store =
                new InMemoryInventoryStore(new IdempotencyTracker(Duration.ofMinutes(1), clock), clock);
        final ShardIdentity identity = new ShardIdentity("inventory-0", "inventory", 0, 3, "localhost", 9091);
        final InventoryProductMapper productMapper = new InventoryProductMapper(identity);
        final InventoryRpcMetrics metrics = new InventoryRpcMetrics(new SimpleMeterRegistry(), identity.instanceId());
        final InventoryMutationDispatcher dispatcher = new InventoryMutationDispatcher(
                store, productMapper, new InventoryMutationOutcomeMapper(productMapper), metrics);
        return new InventoryOrderStream(dispatcher, metrics, identity);
    }
}