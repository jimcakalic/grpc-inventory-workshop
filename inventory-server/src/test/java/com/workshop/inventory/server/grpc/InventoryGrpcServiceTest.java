package com.workshop.inventory.server.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.workshop.grpc.inventory.proto.AllocateRequest;
import com.workshop.grpc.inventory.proto.CreateProductRequest;
import com.workshop.grpc.inventory.proto.CreateProductResponse;
import com.workshop.grpc.inventory.proto.InventoryServiceGrpc;
import com.workshop.grpc.inventory.proto.ListProductsRequest;
import com.workshop.grpc.inventory.proto.OrderCommand;
import com.workshop.grpc.inventory.proto.OrderEvent;
import com.workshop.grpc.inventory.proto.ProductRecord;
import com.workshop.grpc.inventory.proto.ReleaseRequest;
import com.workshop.grpc.inventory.proto.ReplenishItem;
import com.workshop.grpc.inventory.proto.ReplenishSummary;
import com.workshop.grpc.inventory.proto.ReserveRequest;
import com.workshop.grpc.inventory.proto.StreamFrame;
import com.workshop.inventory.server.domain.IdempotencyTracker;
import com.workshop.inventory.server.domain.InMemoryInventoryStore;
import com.workshop.inventory.server.domain.InventoryStore;
import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import com.workshop.inventory.server.registration.ShardIdentity;
import com.workshop.transport.telemetry.GrpcTransportMetrics;
import com.workshop.transport.telemetry.GrpcTransportTelemetryConfiguration;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import io.grpc.testing.StreamRecorder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InventoryGrpcServiceTest {

    private Server server;
    private ManagedChannel channel;
    private InventoryStore store;
    private InventoryGrpcService service;
    private SimpleMeterRegistry telemetryRegistry;

    @BeforeEach
    void startInProcessServer() throws Exception {
        final String serverName = InProcessServerBuilder.generateName();
        final Clock clock = Clock.systemUTC();
        store = new InMemoryInventoryStore(new IdempotencyTracker(Duration.ofMinutes(5), clock), clock);
        final ShardIdentity identity = new ShardIdentity("inventory-0", "inventory", 0, 3, "localhost", 9091);
        final InventoryProductMapper productMapper = new InventoryProductMapper(identity);
        telemetryRegistry = new SimpleMeterRegistry();
        final InventoryRpcMetrics metrics = new InventoryRpcMetrics(telemetryRegistry, identity.instanceId());
        final InventoryMutationDispatcher dispatcher = new InventoryMutationDispatcher(
                store, productMapper, new InventoryMutationOutcomeMapper(productMapper), metrics);
        service = new InventoryGrpcService(
                dispatcher,
                metrics,
                new InventoryReplenishmentStream(dispatcher, metrics, identity),
                new InventoryOrderStream(dispatcher, metrics, identity),
                new InventoryMultiplexedStream(dispatcher, metrics, identity));
        final GrpcTransportTelemetryConfiguration telemetryConfiguration = new GrpcTransportTelemetryConfiguration();
        final GrpcTransportMetrics transportMetrics =
                telemetryConfiguration.grpcTransportMetrics(telemetryRegistry);
        server = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(service)
                .intercept(telemetryConfiguration.grpcServerTelemetryInterceptor(
                        telemetryConfiguration.telemetryContextFactory(), transportMetrics))
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(serverName)
                .directExecutor()
                .intercept(telemetryConfiguration.grpcClientTelemetryInterceptor(
                        telemetryConfiguration.telemetryContextFactory(), transportMetrics))
                .build();
    }

    @AfterEach
    void stopInProcessServer() {
        if (channel != null) {
            channel.shutdownNow();
        }
        if (server != null) {
            server.shutdownNow();
        }
        if (telemetryRegistry != null) {
            telemetryRegistry.close();
        }
    }

    @Test
    void createsReplaysReleasesAndListsProducts() throws Exception {
        final InventoryServiceGrpc.InventoryServiceBlockingStub blockingStub =
                InventoryServiceGrpc.newBlockingStub(channel);
        final CreateProductRequest createRequest = CreateProductRequest.newBuilder()
                .setIdempotencyKey("create-1")
                .setSku("SKU-ONE")
                .setName("Widget")
                .setInitialQuantity(10)
                .build();
        final CreateProductResponse created = blockingStub.createProduct(createRequest);
        assertEquals(10, created.getProduct().getAvailable());
        assertEquals("inventory-0", created.getProduct().getServedByPod());
        assertTrue(blockingStub.createProduct(createRequest).getDeduplicated());

        final StatusRuntimeException alreadyExists = assertThrows(
                StatusRuntimeException.class,
                () -> blockingStub.createProduct(createRequest.toBuilder().setIdempotencyKey("create-2").build()));
        assertEquals(Status.Code.ALREADY_EXISTS, alreadyExists.getStatus().getCode());
        final StatusRuntimeException invalidCreate = assertThrows(
                StatusRuntimeException.class,
                () -> blockingStub.createProduct(createRequest.toBuilder().setIdempotencyKey("").build()));
        assertEquals(Status.Code.INVALID_ARGUMENT, invalidCreate.getStatus().getCode());

        store.reserve("SKU-ONE", 3, "prepare-release");
        final ReleaseRequest releaseRequest = ReleaseRequest.newBuilder()
                .setSku("SKU-ONE")
                .setQuantity(2)
                .setIdempotencyKey("release-1")
                .setExpectedVersion(2L)
                .build();
        final ProductRecord released = blockingStub.release(releaseRequest).getProduct();
        assertEquals(9, released.getAvailable());
        assertEquals(1, released.getReserved());
        final StatusRuntimeException staleVersion = assertThrows(
                StatusRuntimeException.class,
                () -> blockingStub.release(releaseRequest.toBuilder()
                        .setIdempotencyKey("release-stale")
                        .setExpectedVersion(2L)
                        .build()));
        assertEquals(Status.Code.ABORTED, staleVersion.getStatus().getCode());
        final StatusRuntimeException insufficientReserved = assertThrows(
                StatusRuntimeException.class,
                () -> blockingStub.release(releaseRequest.toBuilder()
                        .setIdempotencyKey("release-too-much")
                        .setExpectedVersion(0L)
                        .setQuantity(2)
                        .build()));
        assertEquals(Status.Code.FAILED_PRECONDITION, insufficientReserved.getStatus().getCode());
        final StatusRuntimeException missingProduct = assertThrows(
                StatusRuntimeException.class,
                () -> blockingStub.release(releaseRequest.toBuilder()
                        .setSku("MISSING")
                        .setIdempotencyKey("release-missing")
                        .build()));
        assertEquals(Status.Code.NOT_FOUND, missingProduct.getStatus().getCode());

        final StreamRecorder<ProductRecord> products = StreamRecorder.create();
        InventoryServiceGrpc.newStub(channel).listProducts(
                ListProductsRequest.newBuilder().setSkuPrefix("SKU-").build(), products);
        assertTrue(products.awaitCompletion(2, TimeUnit.SECONDS));
        assertNull(products.getError());
        assertEquals(1, products.getValues().size());
        assertEquals("SKU-ONE", products.getValues().getFirst().getSku());
    }

    @Test
    void recordsTransportMetersForAnInventoryServiceCallThroughConfiguredInterceptors() {
        final InventoryServiceGrpc.InventoryServiceBlockingStub blockingStub =
                InventoryServiceGrpc.newBlockingStub(channel);
        blockingStub.createProduct(CreateProductRequest.newBuilder()
                .setIdempotencyKey("telemetry-create")
                .setSku("SKU-TELEMETRY")
                .setName("Telemetry")
                .setInitialQuantity(3)
                .build());
        final String method = InventoryServiceGrpc.getCreateProductMethod().getFullMethodName();

        assertEquals(1.0, telemetryRegistry.get("grpc.transport.rpc.calls")
                .tags("side", "client", "method", method)
                .counter()
                .count());
        assertEquals(1.0, telemetryRegistry.get("grpc.transport.rpc.calls")
                .tags("side", "server", "method", method)
                .counter()
                .count());
        assertEquals(1.0, telemetryRegistry.get("grpc.transport.rpc.outcomes")
                .tags("side", "client", "method", method, "status", "ok")
                .counter()
                .count());
        assertEquals(1.0, telemetryRegistry.get("grpc.transport.rpc.outcomes")
                .tags("side", "server", "method", method, "status", "ok")
                .counter()
                .count());
    }

    @Test
    void streamsIdempotentReplenishmentAndBatchSummary() throws Exception {
        final StreamRecorder<ReplenishSummary> summary = StreamRecorder.create();
        final StreamObserver<ReplenishItem> request = InventoryServiceGrpc.newStub(channel).replenish(summary);
        final ReplenishItem item = ReplenishItem.newBuilder()
                .setSku("SKU-BATCH")
                .setQuantity(4)
                .setIdempotencyKey("batch-item-1")
                .build();

        request.onNext(item);
        request.onNext(item);
        request.onCompleted();

        assertTrue(summary.awaitCompletion(2, TimeUnit.SECONDS));
        assertNull(summary.getError());
        assertEquals(1, summary.getValues().size());
        assertEquals(2, summary.getValues().getFirst().getItemsProcessed());
        assertEquals(4, summary.getValues().getFirst().getTotalUnitsAdded());
        assertEquals("inventory-0", summary.getValues().getFirst().getServedByPod());
        assertEquals(4, store.inspect("SKU-BATCH").orElseThrow().availableQuantity());

        final StreamRecorder<ReplenishSummary> invalidSummary = StreamRecorder.create();
        final StreamObserver<ReplenishItem> invalidRequest = InventoryServiceGrpc.newStub(channel).replenish(invalidSummary);
        invalidRequest.onNext(item.toBuilder().setIdempotencyKey("").build());
        assertTrue(invalidSummary.awaitCompletion(2, TimeUnit.SECONDS));
        assertEquals(Status.Code.INVALID_ARGUMENT, Status.fromThrowable(invalidSummary.getError()).getCode());

        final StreamRecorder<ReplenishSummary> overflowSummary = StreamRecorder.create();
        final StreamObserver<ReplenishItem> overflowRequest = InventoryServiceGrpc.newStub(channel).replenish(overflowSummary);
        overflowRequest.onNext(ReplenishItem.newBuilder()
                .setSku("SKU-LIMIT")
                .setQuantity(Integer.MAX_VALUE)
                .setIdempotencyKey("limit-item")
                .build());
        overflowRequest.onNext(ReplenishItem.newBuilder()
                .setSku("SKU-AFTER-LIMIT")
                .setQuantity(1)
                .setIdempotencyKey("after-limit")
                .build());
        overflowRequest.onCompleted();
        assertTrue(overflowSummary.awaitCompletion(2, TimeUnit.SECONDS));
        assertEquals(Status.Code.OUT_OF_RANGE, Status.fromThrowable(overflowSummary.getError()).getCode());
    }

    @Test
    void streamsProductsToAPlainObserverWithoutTransportBackpressure() {
        store.replenish("SKU-PLAIN", 3);
        final List<ProductRecord> products = new ArrayList<>();
        final AtomicBoolean completed = new AtomicBoolean();
        service.listProducts(ListProductsRequest.newBuilder().setSkuPrefix("SKU-PLAIN").build(), new StreamObserver<>() {
            @Override
            public void onNext(final ProductRecord product) {
                products.add(product);
            }

            @Override
            public void onError(final Throwable throwable) {
                throw new AssertionError(throwable);
            }

            @Override
            public void onCompleted() {
                completed.set(true);
            }
        });

        assertTrue(completed.get());
        assertEquals(1, products.size());
        assertEquals(3, products.getFirst().getAvailable());
    }

    @Test
    void streamsOrderCommandsAndCorrelatedFrames() throws Exception {
        store.createProduct("seed", "SKU-STREAM", "Stream Widget", 10);
        final StreamRecorder<OrderEvent> orderEvents = StreamRecorder.create();
        final StreamObserver<OrderCommand> orderRequests = InventoryServiceGrpc.newStub(channel).streamOrders(orderEvents);
        orderRequests.onNext(OrderCommand.newBuilder()
                .setCommandId("reserve-1")
                .setReserve(ReserveRequest.newBuilder()
                        .setSku("SKU-STREAM")
                        .setQuantity(2)
                        .setIdempotencyKey("order-reserve")
                        .setExpectedVersion(1L))
                .build());
        orderRequests.onNext(OrderCommand.newBuilder()
                .setCommandId("allocate-1")
                .setAllocate(AllocateRequest.newBuilder()
                        .setSku("SKU-STREAM")
                        .setQuantity(1)
                        .setIdempotencyKey("order-allocate")
                        .setExpectedVersion(2L))
                .build());
        orderRequests.onNext(OrderCommand.newBuilder()
                .setCommandId("failed-reserve")
                .setReserve(ReserveRequest.newBuilder()
                        .setSku("SKU-STREAM")
                        .setQuantity(50)
                        .setIdempotencyKey("order-failed-reserve"))
                .build());
        orderRequests.onNext(OrderCommand.newBuilder()
                .setCommandId("missing-action")
                .build());
        orderRequests.onNext(OrderCommand.newBuilder()
                .setCommandId("failed-allocate")
                .setAllocate(AllocateRequest.newBuilder()
                        .setSku("SKU-STREAM")
                        .setQuantity(50)
                        .setIdempotencyKey("order-failed-allocate"))
                .build());
        orderRequests.onNext(OrderCommand.newBuilder()
                .setReserve(ReserveRequest.newBuilder()
                        .setSku("SKU-STREAM")
                        .setQuantity(1)
                        .setIdempotencyKey("blank-id"))
                .build());
        orderRequests.onCompleted();

        assertTrue(orderEvents.awaitCompletion(2, TimeUnit.SECONDS));
        assertEquals(6, orderEvents.getValues().size());
        assertEquals("reserve-1", orderEvents.getValues().get(0).getCommandId());
        assertEquals(8, orderEvents.getValues().get(0).getReserved().getProduct().getAvailable());
        assertEquals(1, orderEvents.getValues().get(1).getAllocated().getProduct().getAllocated());
        assertEquals(Status.Code.FAILED_PRECONDITION.value(),
                orderEvents.getValues().get(2).getError().getGrpcStatusCode());
        assertEquals(Status.Code.INVALID_ARGUMENT.value(),
                orderEvents.getValues().get(3).getError().getGrpcStatusCode());
        assertEquals(Status.Code.FAILED_PRECONDITION.value(),
                orderEvents.getValues().get(4).getError().getGrpcStatusCode());
        assertEquals(Status.Code.INVALID_ARGUMENT.value(),
                orderEvents.getValues().get(5).getError().getGrpcStatusCode());

        final StreamRecorder<StreamFrame> frames = StreamRecorder.create();
        final StreamObserver<StreamFrame> frameRequests = InventoryServiceGrpc.newStub(channel).multiplexedSession(frames);
        frameRequests.onNext(StreamFrame.newBuilder()
                .setCorrelationId("reserve-frame")
                .setTargetSku("SKU-STREAM")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-STREAM")
                        .setQuantity(1)
                        .setIdempotencyKey("frame-reserve")
                        .setExpectedVersion(3L))
                .build());
        frameRequests.onNext(StreamFrame.newBuilder()
                .setCorrelationId("allocate-frame")
                .setAllocateRequest(AllocateRequest.newBuilder()
                        .setSku("SKU-STREAM")
                        .setQuantity(1)
                        .setIdempotencyKey("frame-allocate")
                        .setExpectedVersion(4L))
                .build());
        frameRequests.onNext(StreamFrame.newBuilder()
                .setCorrelationId("expired")
                .setDeadlineEpochMs(System.currentTimeMillis() - 1000L)
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-STREAM")
                        .setQuantity(1)
                        .setIdempotencyKey("expired-key"))
                .build());
        frameRequests.onNext(StreamFrame.newBuilder()
                .setCorrelationId("misrouted")
                .setTargetSku("OTHER")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-STREAM")
                        .setQuantity(1)
                        .setIdempotencyKey("misrouted-key"))
                .build());
        frameRequests.onNext(StreamFrame.newBuilder()
                .setCorrelationId("insufficient")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-STREAM")
                        .setQuantity(50)
                        .setIdempotencyKey("frame-insufficient"))
                .build());
        frameRequests.onNext(StreamFrame.newBuilder().setCorrelationId("no-payload").build());
        frameRequests.onNext(StreamFrame.newBuilder()
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-STREAM")
                        .setQuantity(1)
                        .setIdempotencyKey("no-correlation"))
                .build());
        frameRequests.onCompleted();

        assertTrue(frames.awaitCompletion(2, TimeUnit.SECONDS));
        assertEquals(7, frames.getValues().size());
        assertEquals("reserve-frame", frames.getValues().get(0).getCorrelationId());
        assertEquals(6, frames.getValues().get(0).getReserveResponse().getProduct().getAvailable());
        assertEquals(2, frames.getValues().get(1).getAllocateResponse().getProduct().getAllocated());
        assertEquals(Status.Code.DEADLINE_EXCEEDED.value(),
                frames.getValues().get(2).getErrorDetail().getGrpcStatusCode());
        assertEquals(Status.Code.INVALID_ARGUMENT.value(),
                frames.getValues().get(3).getErrorDetail().getGrpcStatusCode());
        assertEquals(Status.Code.FAILED_PRECONDITION.value(),
                frames.getValues().get(4).getErrorDetail().getGrpcStatusCode());
        assertEquals(Status.Code.INVALID_ARGUMENT.value(),
                frames.getValues().get(5).getErrorDetail().getGrpcStatusCode());
        assertEquals(Status.Code.INVALID_ARGUMENT.value(),
                frames.getValues().get(6).getErrorDetail().getGrpcStatusCode());
    }
}