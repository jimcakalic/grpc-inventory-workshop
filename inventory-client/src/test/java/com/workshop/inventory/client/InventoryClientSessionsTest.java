package com.workshop.inventory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.workshop.grpc.inventory.proto.AllocateRequest;
import com.workshop.grpc.inventory.proto.AllocateResponse;
import com.workshop.grpc.inventory.proto.InventoryServiceGrpc;
import com.workshop.grpc.inventory.proto.ProductRecord;
import com.workshop.grpc.inventory.proto.ReserveRequest;
import com.workshop.grpc.inventory.proto.ReserveResponse;
import com.workshop.grpc.inventory.proto.StreamFrame;
import com.workshop.inventory.client.multiplex.CorrelatedFrame;
import com.workshop.transport.telemetry.GrpcTransportMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class InventoryClientSessionsTest {

    private Server server;
    private ManagedChannel channel;
    private ScheduledExecutorService scheduler;
    private InventoryClientSessions sessions;

    @AfterEach
    void stopResources() {
        if (sessions != null) {
            sessions.stop();
        }
        if (channel != null) {
            channel.shutdownNow();
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        if (server != null) {
            server.shutdownNow();
        }
    }

    @Test
    void routesBothMutationTypesAndFailsRequestsOnTheInterruptedShard() throws Exception {
        final AtomicInteger opened = new AtomicInteger();
        final AtomicReference<StreamObserver<StreamFrame>> secondShardResponse = new AtomicReference<>();
        final CountDownLatch interrupted = new CountDownLatch(1);
        final CountDownLatch reconnected = new CountDownLatch(1);
        final String serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(new InventoryServiceGrpc.InventoryServiceImplBase() {
                    @Override
                    public StreamObserver<StreamFrame> multiplexedSession(
                            final StreamObserver<StreamFrame> responseObserver) {
                        final int streamNumber = opened.incrementAndGet();
                        if (streamNumber == 2) {
                            secondShardResponse.set(responseObserver);
                        }
                        if (streamNumber > 2) {
                            reconnected.countDown();
                        }
                        return new StreamObserver<>() {
                            @Override
                            public void onNext(final StreamFrame request) {
                                if ("interrupt".equals(request.getCorrelationId())) {
                                    responseObserver.onError(Status.UNAVAILABLE.asRuntimeException());
                                    interrupted.countDown();
                                } else if (!request.getCorrelationId().startsWith("pending")) {
                                    responseObserver.onNext(response(request));
                                }
                            }

                            @Override
                            public void onError(final Throwable throwable) {
                            }

                            @Override
                            public void onCompleted() {
                                responseObserver.onCompleted();
                            }
                        };
                    }
                })
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(serverName).directExecutor().build();
        scheduler = Executors.newSingleThreadScheduledExecutor(
                Thread.ofVirtual().name("inventory-client-sessions-test-", 0).factory());
        final InventoryClientSettings settings = new InventoryClientSettings("inventory", "inventory-", 2, 10L);
        final InventoryClientShardSessionFactory sessionFactory =
                new InventoryClientShardSessionFactory(channel, scheduler, settings, backoffFactory(settings));
        sessions = new InventoryClientSessions(sessionFactory, settings, scheduler, Clock.systemUTC(), mock(Counter.class));

        assertThrows(ExecutionException.class, () -> sessions.send(reserve("before-start", "SKU-A")).get());
        sessions.stop();
        sessions.start();
        sessions.start();
        assertEquals(4, sessions.send(reserve("reserve", "SKU-A")).get(2, TimeUnit.SECONDS)
                .frame().getReserveResponse().getProduct().getAvailable());
        assertEquals(2, sessions.send(allocate("allocate", "SKU-B")).get(2, TimeUnit.SECONDS)
                .frame().getAllocateResponse().getProduct().getAllocated());
        assertThrows(NullPointerException.class, () -> sessions.send(null));
        assertThrows(ExecutionException.class,
                () -> sessions.send(new CorrelatedFrame(StreamFrame.newBuilder()
                        .setCorrelationId("no-payload")
                        .build()))
                        .get());
        assertThrows(ExecutionException.class, () -> sessions.send(reserve("blank-sku", "")).get());

        final var shardZeroRequest = sessions.send(reserve("pending-zero", "SKU-0"));
        final var shardOneRequest = sessions.send(reserve("pending-one", "SKU-1"));
        final var interruptedRequest = sessions.send(reserve("interrupt", "SKU-0"));
        assertTrue(interrupted.await(2, TimeUnit.SECONDS));
        assertTrue(reconnected.await(2, TimeUnit.SECONDS));
        assertThrows(ExecutionException.class, () -> shardZeroRequest.get(2, TimeUnit.SECONDS));
        assertThrows(ExecutionException.class, () -> interruptedRequest.get(2, TimeUnit.SECONDS));
        assertFalse(shardOneRequest.isDone());
        secondShardResponse.get().onNext(StreamFrame.newBuilder()
                .setCorrelationId("pending-one")
                .setReserveResponse(ReserveResponse.newBuilder()
                        .setProduct(ProductRecord.newBuilder().setSku("SKU-1").setAvailable(3)))
                .build());
        assertEquals(3, shardOneRequest.get(2, TimeUnit.SECONDS)
                .frame().getReserveResponse().getProduct().getAvailable());

        sessions.stop();
        assertThrows(ExecutionException.class, () -> sessions.send(reserve("after-stop", "SKU-A")).get());
    }

    @Test
    void validatesSessionGroupAndFactoryDependenciesAndShardBounds() {
        final ManagedChannel mockChannel = mock(ManagedChannel.class);
        final ScheduledExecutorService mockScheduler = mock(ScheduledExecutorService.class);
        final InventoryClientSettings settings = new InventoryClientSettings("inventory", "inventory-", 1, 10L);
        final ReconnectBackoffFactory backoffFactory = backoffFactory(settings);
        assertThrows(NullPointerException.class,
                () -> new InventoryClientShardSessionFactory(null, mockScheduler, settings, backoffFactory));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientShardSessionFactory(mockChannel, null, settings, backoffFactory));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientShardSessionFactory(mockChannel, mockScheduler, null, backoffFactory));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientShardSessionFactory(mockChannel, mockScheduler, settings, null));
        final InventoryClientShardSessionFactory factory =
                new InventoryClientShardSessionFactory(mockChannel, mockScheduler, settings, backoffFactory);
        assertThrows(IllegalArgumentException.class, () -> factory.create(-1, frame -> {}, error -> {}));
        assertThrows(IllegalArgumentException.class, () -> factory.create(1, frame -> {}, error -> {}));
        assertThrows(NullPointerException.class, () -> factory.create(0, null, error -> {}));
        assertThrows(NullPointerException.class, () -> factory.create(0, frame -> {}, null));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientSessions(null, settings, mockScheduler, Clock.systemUTC(), mock(Counter.class)));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientSessions(factory, null, mockScheduler, Clock.systemUTC(), mock(Counter.class)));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientSessions(factory, settings, null, Clock.systemUTC(), mock(Counter.class)));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientSessions(factory, settings, mockScheduler, null, mock(Counter.class)));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientSessions(factory, settings, mockScheduler, Clock.systemUTC(), null));
    }

    @Test
    void selectsSharedTransportMetricsAndRejectsAmbiguousMetricRecorders() {
        final InventoryClientSettings settings = new InventoryClientSettings("inventory", "inventory-", 1, 10L);
        final ScheduledExecutorService testScheduler = Executors.newSingleThreadScheduledExecutor(
                Thread.ofVirtual().name("inventory-client-metrics-test-", 0).factory());
        final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        try {
            final GrpcTransportMetrics transportMetrics = new GrpcTransportMetrics(meterRegistry, 100);
            final InventoryClientShardSessionFactory factory = new InventoryClientShardSessionFactory(
                    mock(ManagedChannel.class), testScheduler, settings, backoffFactory(settings));

            assertThrows(IllegalArgumentException.class,
                    () -> new InventoryClientSessions(null, null, null, null, null, null));
            assertThrows(IllegalArgumentException.class,
                    () -> new InventoryClientSessions(
                            null, null, null, null, mock(Counter.class), transportMetrics));

            final InventoryClientSessions sharedMetricsSessions = new InventoryClientSessions(
                    factory, settings, testScheduler, Clock.systemUTC(), null, transportMetrics);
            assertThrows(IllegalStateException.class,
                    () -> sharedMetricsSessions.writeFrame(reserve("missing-session", "SKU-A")));
            assertThrows(ExecutionException.class,
                    () -> sharedMetricsSessions.send(reserve("before-start", "SKU-A")).get());
        } finally {
            testScheduler.shutdownNow();
            meterRegistry.close();
        }
    }

    private ReconnectBackoffFactory backoffFactory(final InventoryClientSettings settings) {
        return new ReconnectBackoffFactory(
                Duration.ofMillis(settings.reconnectDelay()),
                Duration.ofMillis(settings.capMillis()),
                settings.jitterFraction(),
                settings.retryBudget());
    }

    private static StreamFrame response(final StreamFrame request) {
        final ProductRecord product = ProductRecord.newBuilder()
                .setSku("SKU")
                .setName("Item")
                .setAvailable(4)
                .setAllocated(2)
                .build();
        final StreamFrame.Builder response = StreamFrame.newBuilder().setCorrelationId(request.getCorrelationId());
        if (request.getPayloadCase() == StreamFrame.PayloadCase.RESERVE_REQUEST) {
            response.setReserveResponse(ReserveResponse.newBuilder().setProduct(product));
        } else {
            response.setAllocateResponse(AllocateResponse.newBuilder().setProduct(product));
        }
        return response.build();
    }

    private static CorrelatedFrame reserve(final String correlationId, final String sku) {
        return new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId(correlationId)
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku(sku)
                        .setQuantity(1)
                        .setIdempotencyKey("retry-" + correlationId))
                .build());
    }

    private static CorrelatedFrame allocate(final String correlationId, final String sku) {
        return new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId(correlationId)
                .setAllocateRequest(AllocateRequest.newBuilder()
                        .setSku(sku)
                        .setQuantity(1)
                        .setIdempotencyKey("retry-" + correlationId))
                .build());
    }
}