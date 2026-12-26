package com.workshop.inventory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.workshop.transport.security.GrpcTlsContexts;

import com.workshop.grpc.inventory.proto.AllocateRequest;
import com.workshop.grpc.inventory.proto.AllocateResponse;
import com.workshop.grpc.inventory.proto.InventoryServiceGrpc;
import com.workshop.grpc.inventory.proto.ListProductsRequest;
import com.workshop.grpc.inventory.proto.ProductRecord;
import com.workshop.grpc.inventory.proto.ReserveRequest;
import com.workshop.grpc.inventory.proto.ReserveResponse;
import com.workshop.grpc.inventory.proto.StreamFrame;
import com.workshop.inventory.client.multiplex.CorrelatedFrame;
import com.workshop.grpc.registry.proto.EndpointSnapshot;
import com.workshop.grpc.registry.proto.RegistryServiceGrpc;
import com.workshop.grpc.registry.proto.ServiceEndpoint;
import com.workshop.grpc.common.routing.RoutingHeaders;
import io.micrometer.core.instrument.Counter;
import io.grpc.ManagedChannel;
import io.grpc.CallOptions;
import io.grpc.MethodDescriptor;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class InventoryClientTransportLifecycleTest {

    private Server registryServer;
    private Server inventoryServer;
    private ManagedChannel registryChannel;
    private ScheduledExecutorService scheduler;
    private InventoryClientTransportLifecycle transport;
    private InventorySnapshotPollingLifecycle pollingLifecycle;

    @AfterEach
    void stopResources() {
        if (pollingLifecycle != null) {
            pollingLifecycle.stop();
        }
        if (transport != null) {
            transport.stop();
        }
        if (registryChannel != null) {
            registryChannel.shutdownNow();
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        if (inventoryServer != null) {
            inventoryServer.shutdownNow();
        }
        if (registryServer != null) {
            registryServer.shutdownNow();
        }
    }

    @Test
    void resolvesRegistryAddressesMultiplexesFramesAndFeedsDashboardSnapshots() throws Exception {
        final int inventoryPort = availablePort();
        final InventoryGrpcServiceImpl inventoryService = new InventoryGrpcServiceImpl();
        final AtomicReference<String> routedInstance = new AtomicReference<>();
        inventoryServer = ServerBuilder.forPort(inventoryPort)
                .intercept(new ServerInterceptor() {
                    @Override
                    public <RequestT, ResponseT> ServerCall.Listener<RequestT> interceptCall(
                            final ServerCall<RequestT, ResponseT> call,
                            final Metadata headers,
                            final ServerCallHandler<RequestT, ResponseT> next) {
                        if (call.getMethodDescriptor().getFullMethodName().endsWith("/MultiplexedSession")) {
                            routedInstance.set(headers.get(RoutingHeaders.TARGET_INSTANCE));
                        }
                        return next.startCall(call, headers);
                    }
                })
                .addService(inventoryService)
                .build()
                .start();

        final String registryName = InProcessServerBuilder.generateName();
        final AtomicReference<StreamObserver<EndpointSnapshot>> endpointWatcher = new AtomicReference<>();
        registryServer = InProcessServerBuilder.forName(registryName)
                .directExecutor()
                .addService(new RegistryServiceGrpc.RegistryServiceImplBase() {
                    @Override
                    public void watchEndpoints(
                            final com.workshop.grpc.registry.proto.WatchRequest request,
                            final StreamObserver<EndpointSnapshot> responseObserver) {
                        assertEquals("inventory", request.getServiceName());
                        endpointWatcher.set(responseObserver);
                        responseObserver.onNext(EndpointSnapshot.newBuilder()
                                .setServiceName("inventory")
                                .addEndpoints(ServiceEndpoint.newBuilder()
                                        .setInstanceId("inventory-0")
                                        .setHost("localhost")
                                        .setPort(inventoryPort)
                                        .setShardId(0)
                                        .setTotalShards(1)
                                        .build())
                                .build());
                    }
                })
                .build()
                .start();
        registryChannel = InProcessChannelBuilder.forName(registryName).directExecutor().build();
        scheduler = Executors.newSingleThreadScheduledExecutor(
                Thread.ofVirtual().name("inventory-client-test-scheduler-", 0).factory());
        transport = createTransport(
                registryChannel,
                scheduler,
                new InventoryClientSettings("inventory", "inventory-", 1, 20L),
                new NettyInventoryChannelFactory(new GrpcTlsContexts()));
        transport.start();
        transport.start();
        assertTrue(transport.isAutoStartup());
        assertEquals(0, transport.getPhase());

        final InventorySnapshotFeed feed = new InventorySnapshotFeed();
        final CountDownLatch snapshotObserved = new CountDownLatch(1);
        final CountDownLatch updatedSnapshotObserved = new CountDownLatch(1);
        final AtomicReference<ProductRecord> published = new AtomicReference<>();
        feed.subscribe(snapshot -> {
            published.set(snapshot);
            snapshotObserved.countDown();
            if (snapshot.getAvailable() == 7) {
                updatedSnapshotObserved.countDown();
            }
        });
        pollingLifecycle = new InventorySnapshotPollingLifecycle(transport, feed, scheduler, 20L);
        pollingLifecycle.start();
        assertTrue(snapshotObserved.await(5, TimeUnit.SECONDS));

        final StreamFrame requestFrame = StreamFrame.newBuilder()
                .setCorrelationId("client-reserve")
                .setTargetSku("SKU-CLIENT")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-CLIENT")
                        .setQuantity(2)
                        .setIdempotencyKey("client-reserve-key")
                        .setExpectedVersion(1L))
                .build();
        final CorrelatedFrame response = transport.send(
                new CorrelatedFrame(requestFrame), Duration.ofSeconds(2)).get(5, TimeUnit.SECONDS);
        assertEquals("client-reserve", response.correlationId());
        assertEquals(7, response.frame().getReserveResponse().getProduct().getAvailable());
        assertEquals("inventory-0", routedInstance.get());
        final CorrelatedFrame allocationResponse = transport.send(new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("client-allocate")
                .setTargetSku("SKU-CLIENT")
                .setAllocateRequest(AllocateRequest.newBuilder()
                        .setSku("SKU-CLIENT")
                        .setQuantity(1)
                        .setIdempotencyKey("client-allocate-key"))
                .build())).get(5, TimeUnit.SECONDS);
        assertEquals("client-allocate", allocationResponse.correlationId());
        assertEquals(1, allocationResponse.frame().getAllocateResponse().getProduct().getAllocated());
        assertTrue(updatedSnapshotObserved.await(5, TimeUnit.SECONDS));
        assertTrue(pollingLifecycle.isRunning());
        assertEquals("SKU-CLIENT", published.get().getSku());
        assertEquals(7, published.get().getAvailable());
        pollingLifecycle.stop();
        transport.stop();
        assertFalse(transport.isRunning());
        assertFalse(pollingLifecycle.isRunning());
        transport.stop();
        final AtomicReference<Throwable> stoppedListing = new AtomicReference<>();
        transport.listProducts(ListProductsRequest.getDefaultInstance(), new StreamObserver<>() {
            @Override
            public void onNext(final ProductRecord product) {
            }

            @Override
            public void onError(final Throwable throwable) {
                stoppedListing.set(throwable);
            }

            @Override
            public void onCompleted() {
            }
        });
        assertEquals(Status.Code.UNAVAILABLE, Status.fromThrowable(stoppedListing.get()).getCode());
        assertNotNull(endpointWatcher.get());
    }

    @Test
    void rejectsInvalidConfigurationAndFailsCallsBeforeStartup() throws Exception {
        final ManagedChannel registry = mock(ManagedChannel.class);
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final InventoryClientSettings settings = new InventoryClientSettings("inventory", "inventory-", 1, 10);
        final InventoryChannelFactory channelFactory = new NettyInventoryChannelFactory(new GrpcTlsContexts());
        final Clock clock = Clock.systemUTC();
        final Counter timeoutCounter = mock(Counter.class);
        final ReconnectBackoffFactory backoffFactory = createBackoffFactory(settings);
        assertThrows(NullPointerException.class,
                () -> new InventoryClientTransportLifecycle(
                        null, scheduler, settings, channelFactory, clock, timeoutCounter, backoffFactory));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientTransportLifecycle(
                        registry, null, settings, channelFactory, clock, timeoutCounter, backoffFactory));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientTransportLifecycle(
                        registry, scheduler, settings, null, clock, timeoutCounter, backoffFactory));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientTransportLifecycle(
                        registry, scheduler, settings, channelFactory, null, timeoutCounter, backoffFactory));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientTransportLifecycle(
                        registry, scheduler, settings, channelFactory, clock, (Counter) null, backoffFactory));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientTransportLifecycle(
                        registry, scheduler, settings, channelFactory, clock, timeoutCounter, null));

        final InventoryClientTransportLifecycle inactive = createTransport(registry, scheduler, settings, channelFactory);
        final CompletableFuture<CorrelatedFrame> failed = inactive.send(new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("before-start")
                .setAllocateRequest(AllocateRequest.newBuilder()
                        .setSku("SKU")
                        .setQuantity(1)
                        .setIdempotencyKey("retry"))
                .build()));
        final ExecutionException error = assertThrows(ExecutionException.class, failed::get);
        assertTrue(error.getCause() instanceof IllegalStateException);
        assertTrue(inactive.send(new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("explicit-deadline-before-start")
                .setAllocateRequest(AllocateRequest.newBuilder()
                        .setSku("SKU")
                        .setQuantity(1)
                        .setIdempotencyKey("deadline"))
                .build()), Duration.ofSeconds(1)).isCompletedExceptionally());
        final AtomicReference<Throwable> listingError = new AtomicReference<>();
        inactive.listProducts(ListProductsRequest.newBuilder().build(), new StreamObserver<>() {
            @Override
            public void onNext(final ProductRecord productRecord) {
            }

            @Override
            public void onError(final Throwable throwable) {
                listingError.set(throwable);
            }

            @Override
            public void onCompleted() {
            }
        });
        assertEquals(Status.Code.UNAVAILABLE, Status.fromThrowable(listingError.get()).getCode());
        inactive.stop();
    }

    @Test
    void cleansUpWhenChannelOrShardSessionStartupFails() {
        final ManagedChannel registry = mock(ManagedChannel.class);
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final InventoryClientSettings settings = new InventoryClientSettings("inventory", "inventory-", 1, 10L);
        final InventoryClientTransportLifecycle channelFailure = createTransport(
                registry,
                scheduler,
                settings,
                target -> {
                    throw new IllegalStateException("channel factory failed");
                });
        assertThrows(IllegalStateException.class, channelFailure::start);
        assertFalse(channelFailure.isRunning());
        channelFailure.stop();

        @SuppressWarnings("unchecked")
        final ManagedChannel brokenChannel = mock(ManagedChannel.class);
        when(brokenChannel.<StreamFrame, StreamFrame>newCall(
                any(MethodDescriptor.class), any(CallOptions.class)))
                .thenThrow(new IllegalStateException("session start failed"));
        final InventoryClientTransportLifecycle sessionFailure = createTransport(
                registry, scheduler, settings, target -> brokenChannel);
        assertThrows(IllegalStateException.class, sessionFailure::start);
        assertFalse(sessionFailure.isRunning());
        sessionFailure.stop();
    }

    @Test
    void cleansUpProviderAndSessionResourcesWhenChannelStartupFails() {
        final ManagedChannel registry = mock(ManagedChannel.class);
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final InventoryClientSettings settings = new InventoryClientSettings("inventory", "inventory-", 1, 10L);
        final InventoryClientTransportLifecycle beforeChannelCreation = createTransport(
                registry,
                scheduler,
                settings,
                target -> {
                    throw new IllegalStateException("channel factory failed");
                });
        assertThrows(IllegalStateException.class, beforeChannelCreation::start);
        assertFalse(beforeChannelCreation.isRunning());
        beforeChannelCreation.stop();

        @SuppressWarnings("unchecked")
        final ManagedChannel failedSessionChannel = mock(ManagedChannel.class);
        when(failedSessionChannel.<StreamFrame, StreamFrame>newCall(
                any(MethodDescriptor.class), any(CallOptions.class)))
                .thenThrow(new IllegalStateException("session creation failed"));
        final InventoryClientTransportLifecycle afterSessionCreation = createTransport(
                registry,
                scheduler,
                settings,
                target -> failedSessionChannel);
        assertThrows(IllegalStateException.class, afterSessionCreation::start);
        assertFalse(afterSessionCreation.isRunning());
        afterSessionCreation.stop();
    }

    private static int availablePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private InventoryClientTransportLifecycle createTransport(
            final ManagedChannel registry,
            final ScheduledExecutorService reconnectScheduler,
            final InventoryClientSettings settings,
            final InventoryChannelFactory channelFactory) {
        return new InventoryClientTransportLifecycle(
                registry,
                reconnectScheduler,
                settings,
                channelFactory,
                Clock.systemUTC(),
                mock(Counter.class),
                createBackoffFactory(settings));
    }

    private ReconnectBackoffFactory createBackoffFactory(final InventoryClientSettings settings) {
        return new ReconnectBackoffFactory(
                Duration.ofMillis(settings.reconnectDelay()),
                Duration.ofMillis(settings.capMillis()),
                settings.jitterFraction(),
                settings.retryBudget());
    }

    private static final class InventoryGrpcServiceImpl extends InventoryServiceGrpc.InventoryServiceImplBase {

        @Override
        public StreamObserver<StreamFrame> multiplexedSession(final StreamObserver<StreamFrame> responseObserver) {
            return new StreamObserver<>() {
                @Override
                public void onNext(final StreamFrame request) {
                    if (request.getPayloadCase() == StreamFrame.PayloadCase.RESERVE_REQUEST) {
                        final ProductRecord product = product(request.getReserveRequest().getSku(), 7, 2, 0);
                        responseObserver.onNext(StreamFrame.newBuilder()
                                .setCorrelationId(request.getCorrelationId())
                                .setReserveResponse(ReserveResponse.newBuilder().setProduct(product))
                                .build());
                    } else {
                        final ProductRecord product = product(request.getAllocateRequest().getSku(), 6, 2, 1);
                        responseObserver.onNext(StreamFrame.newBuilder()
                                .setCorrelationId(request.getCorrelationId())
                                .setAllocateResponse(AllocateResponse.newBuilder().setProduct(product))
                                .build());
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

        @Override
        public void listProducts(
                final ListProductsRequest request,
                final StreamObserver<ProductRecord> responseObserver) {
            responseObserver.onNext(ProductRecord.newBuilder()
                    .setSku("SKU-CLIENT")
                    .setName("Client Widget")
                    .setAvailable(7)
                    .setReserved(2)
                    .setVersion(2L)
                    .setServedByPod("inventory-0")
                    .build());
            responseObserver.onCompleted();
        }

        private ProductRecord product(final String sku, final int available, final int reserved, final int allocated) {
            return ProductRecord.newBuilder()
                    .setSku(sku)
                    .setName("Client Widget")
                    .setAvailable(available)
                    .setReserved(reserved)
                    .setAllocated(allocated)
                    .setVersion(2L)
                    .setServedByPod("inventory-0")
                    .build();
        }
    }
}