package com.workshop.inventory.server.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.workshop.grpc.inventory.proto.AllocateRequest;
import com.workshop.grpc.inventory.proto.ReserveRequest;
import com.workshop.grpc.inventory.proto.StreamFrame;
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

class InventoryMultiplexedStreamTest {

    @Test
    void validatesCorrelatedReserveAllocateAndTerminalFramePaths() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        final InventoryMultiplexedStream stream = multiplexedStream(registry);
        final List<StreamFrame> responses = new ArrayList<>();
        final StreamObserver<StreamFrame> requests = stream.open(observer(responses));
        requests.onNext(reserve("reserve", "SKU-MUX", "SKU-MUX", 2, 1L, 0L));
        requests.onNext(allocate("allocate", "SKU-MUX", "SKU-MUX", 1, 2L));
        requests.onNext(reserve("future", "SKU-MUX", "SKU-MUX", 1, 3L, System.currentTimeMillis() + 60_000L));
        requests.onNext(reserve("expired", "SKU-MUX", "SKU-MUX", 1, 0L, System.currentTimeMillis() - 1L));
        requests.onNext(reserve("wrong-reserve", "OTHER", "SKU-MUX", 1, 0L, 0L));
        requests.onNext(allocate("wrong-allocate", "OTHER", "SKU-MUX", 1, 0L));
        requests.onNext(StreamFrame.newBuilder().setCorrelationId("wrong-empty").setTargetSku("SKU-MUX").build());
        requests.onNext(reserve("", "", "SKU-MUX", 1, 0L, 0L));
        requests.onNext(allocate("insufficient", "", "SKU-MUX", 99, 0L));
        requests.onCompleted();
        requests.onNext(reserve("late", "SKU-MUX", "SKU-MUX", 1, 0L, 0L));
        requests.onCompleted();

        assertEquals(9, responses.size());
        assertEquals(8, responses.get(0).getReserveResponse().getProduct().getAvailable());
        assertEquals(1, responses.get(1).getAllocateResponse().getProduct().getAllocated());
        assertEquals(6, responses.get(2).getReserveResponse().getProduct().getAvailable());
        assertEquals(Status.Code.DEADLINE_EXCEEDED.value(), responses.get(3).getErrorDetail().getGrpcStatusCode());
        assertEquals(Status.Code.INVALID_ARGUMENT.value(), responses.get(4).getErrorDetail().getGrpcStatusCode());
        assertEquals(Status.Code.INVALID_ARGUMENT.value(), responses.get(5).getErrorDetail().getGrpcStatusCode());
        assertEquals(Status.Code.INVALID_ARGUMENT.value(), responses.get(6).getErrorDetail().getGrpcStatusCode());
        assertEquals(Status.Code.INVALID_ARGUMENT.value(), responses.get(7).getErrorDetail().getGrpcStatusCode());
        assertEquals(Status.Code.FAILED_PRECONDITION.value(), responses.get(8).getErrorDetail().getGrpcStatusCode());

        final List<StreamFrame> interruptedResponses = new ArrayList<>();
        final StreamObserver<StreamFrame> interrupted = stream.open(observer(interruptedResponses));
        interrupted.onError(Status.UNAVAILABLE.asRuntimeException());
        interrupted.onCompleted();
        assertEquals(0, interruptedResponses.size());
        registry.close();
    }

    @Test
    void countsOneAbortedFailureForTheMultiplexedFrameInsteadOfItsNestedCommand() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        final InventoryMultiplexedStream stream = multiplexedStream(registry);
        final List<StreamFrame> responses = new ArrayList<>();
        stream.open(observer(responses)).onNext(reserve("version-conflict", "SKU-MUX", "SKU-MUX", 1, 99L, 0L));

        assertEquals(Status.Code.ABORTED.value(), responses.getFirst().getErrorDetail().getGrpcStatusCode());
        assertEquals(1.0, registry.get("workshop.inventory.grpc.failures")
                .tag("status", "ABORTED")
                .counter()
                .count());
        assertEquals(1.0, registry.get("workshop.inventory.grpc.rpc.duration")
                .tag("rpc", "MultiplexedReserve")
                .tag("status", "ABORTED")
                .timer()
                .count());
        assertEquals(1.0, registry.get("workshop.inventory.grpc.rpc.duration")
                .tag("rpc", "MultiplexedCommand")
                .tag("status", "ABORTED")
                .timer()
                .count());
        registry.close();
    }

    private static StreamFrame reserve(
            final String correlationId,
            final String targetSku,
            final String sku,
            final int quantity,
            final long expectedVersion,
            final long deadline) {
        return StreamFrame.newBuilder()
                .setCorrelationId(correlationId)
                .setTargetSku(targetSku)
                .setDeadlineEpochMs(deadline)
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku(sku)
                        .setQuantity(quantity)
                        .setExpectedVersion(expectedVersion)
                        .setIdempotencyKey("reserve-" + correlationId))
                .build();
    }

    private static StreamFrame allocate(
            final String correlationId,
            final String targetSku,
            final String sku,
            final int quantity,
            final long expectedVersion) {
        return StreamFrame.newBuilder()
                .setCorrelationId(correlationId)
                .setTargetSku(targetSku)
                .setAllocateRequest(AllocateRequest.newBuilder()
                        .setSku(sku)
                        .setQuantity(quantity)
                        .setExpectedVersion(expectedVersion)
                        .setIdempotencyKey("allocate-" + correlationId))
                .build();
    }

    private static StreamObserver<StreamFrame> observer(final List<StreamFrame> responses) {
        return new StreamObserver<>() {
            @Override
            public void onNext(final StreamFrame response) {
                responses.add(response);
            }

            @Override
            public void onError(final Throwable throwable) {
            }

            @Override
            public void onCompleted() {
            }
        };
    }

    private static InventoryMultiplexedStream multiplexedStream(final SimpleMeterRegistry registry) {
        final Clock clock = Clock.systemUTC();
        final InMemoryInventoryStore store =
                new InMemoryInventoryStore(new IdempotencyTracker(Duration.ofMinutes(1), clock), clock);
        store.createProduct("seed", "SKU-MUX", "Multiplex", 10);
        final ShardIdentity identity = new ShardIdentity("inventory-0", "inventory", 0, 3, "localhost", 9091);
        final InventoryProductMapper productMapper = new InventoryProductMapper(identity);
        final InventoryRpcMetrics metrics = new InventoryRpcMetrics(registry, identity.instanceId());
        final InventoryMutationDispatcher dispatcher = new InventoryMutationDispatcher(
                store, productMapper, new InventoryMutationOutcomeMapper(productMapper), metrics);
        return new InventoryMultiplexedStream(dispatcher, metrics, identity);
    }
}