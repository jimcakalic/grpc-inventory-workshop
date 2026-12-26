package com.workshop.inventory.server.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.workshop.grpc.inventory.proto.CreateProductRequest;
import com.workshop.grpc.inventory.proto.InventoryServiceGrpc;
import com.workshop.grpc.inventory.proto.OrderCommand;
import com.workshop.grpc.inventory.proto.OrderEvent;
import com.workshop.inventory.server.domain.InventoryMutationAdmission;
import com.workshop.inventory.server.domain.IdempotencyTracker;
import com.workshop.inventory.server.domain.InMemoryInventoryStore;
import com.workshop.inventory.server.domain.InventoryStore;
import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import com.workshop.inventory.server.registration.ShardIdentity;
import com.workshop.transport.security.GrpcTlsContexts;
import com.workshop.transport.telemetry.GrpcTransportMetrics;
import com.workshop.transport.telemetry.GrpcTransportTelemetryConfiguration;
import io.grpc.Channel;
import io.grpc.ClientInterceptors;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.stub.StreamObserver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class InventoryGrpcServerLifecycleTest {

    private final List<InventoryGrpcServerLifecycle> lifecycles = new ArrayList<>();
    private final List<ManagedChannel> channels = new ArrayList<>();
    private final List<Server> servers = new ArrayList<>();
    private final List<SimpleMeterRegistry> telemetryRegistries = new ArrayList<>();

    @AfterEach
    void closesOwnedGrpcResources() {
        lifecycles.forEach(InventoryGrpcServerLifecycle::stop);
        channels.forEach(ManagedChannel::shutdownNow);
        servers.forEach(Server::shutdownNow);
        telemetryRegistries.forEach(SimpleMeterRegistry::close);

        boolean allTerminated = true;
        boolean interrupted = false;
        for (ManagedChannel channel : channels) {
            try {
                allTerminated &= channel.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                interrupted = true;
                allTerminated = false;
            }
        }
        for (Server server : servers) {
            try {
                allTerminated &= server.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                interrupted = true;
                allTerminated = false;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        assertTrue(allTerminated, "all test-owned gRPC resources must terminate");
    }

    @Test
    void startsAndStopsTheVirtualThreadServerIdempotently() throws IOException {
        final InventoryGrpcServerLifecycle lifecycle = lifecycle(service(), availablePort(), true, 500L);
        assertTrue(lifecycle.isAutoStartup());
        assertEquals(0, lifecycle.getPhase());
        assertFalse(lifecycle.isRunning());
        lifecycle.stop();

        lifecycle.start();
        assertTrue(lifecycle.isRunning());
        lifecycle.start();
        final AtomicBoolean stopped = new AtomicBoolean();
        lifecycle.stop(() -> stopped.set(true));
        assertTrue(stopped.get());
        assertFalse(lifecycle.isRunning());
        lifecycle.stop();
    }

    @Test
    void recordsTransportMetricsThroughTelemetryWiredServerLifecycle() throws IOException {
        final int port = availablePort();
        final SimpleMeterRegistry telemetryRegistry = new SimpleMeterRegistry();
        telemetryRegistries.add(telemetryRegistry);
        final GrpcTransportTelemetryConfiguration telemetry = new GrpcTransportTelemetryConfiguration();
        final GrpcTransportMetrics metrics = telemetry.grpcTransportMetrics(telemetryRegistry);
        final InventoryGrpcServerLifecycle telemetryLifecycle = new InventoryGrpcServerLifecycle(
                service(),
                port,
                true,
                500L,
                new InventoryMutationAdmission(),
                new GrpcTlsContexts(),
                telemetry.grpcServerTelemetryInterceptor(telemetry.telemetryContextFactory(), metrics));
        lifecycles.add(telemetryLifecycle);
        telemetryLifecycle.start();
        final ManagedChannel rawChannel = track(
                NettyChannelBuilder.forAddress("localhost", port).usePlaintext().build());
        final Channel clientChannel = ClientInterceptors.intercept(
                rawChannel,
                telemetry.grpcClientTelemetryInterceptor(telemetry.telemetryContextFactory(), metrics));
        InventoryServiceGrpc.newBlockingStub(clientChannel).createProduct(CreateProductRequest.newBuilder()
                .setIdempotencyKey("lifecycle-telemetry")
                .setSku("SKU-LIFECYCLE")
                .setName("Lifecycle")
                .setInitialQuantity(2)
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
    }

    @Test
    void rejectsInvalidServerSettingsAndCleansUpAfterBindFailure() throws IOException {
        final InventoryGrpcService service = service();
        assertThrows(NullPointerException.class, () -> new InventoryGrpcServerLifecycle(null, 9091, true, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryGrpcServerLifecycle(service, 0, true, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryGrpcServerLifecycle(service, 65_536, true, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryGrpcServerLifecycle(service, 9091, true, 0));

        final int port = availablePort();
        final Server occupyingServer = track(ServerBuilder.forPort(port).addService(service).build().start());
        final InventoryGrpcServerLifecycle lifecycle = lifecycle(service, port, true, 10);
        try {
            assertThrows(IllegalStateException.class, lifecycle::start);
            assertFalse(lifecycle.isRunning());
            lifecycle.stop();
        } finally {
            occupyingServer.shutdownNow();
        }
    }

    @Test
    void forcesServerTerminationWhenAnOrderStreamRemainsOpen() throws Exception {
        final int port = availablePort();
        final InventoryGrpcServerLifecycle lifecycle = lifecycle(service(), port, false, 10L);
        lifecycle.start();
        final ManagedChannel channel = track(openOrderStream(port));

        lifecycle.stop();

        assertFalse(lifecycle.isRunning());
        final InventoryGrpcServerLifecycle replacement = lifecycle(service(), port, false, 500L);
        replacement.start();
        assertTrue(replacement.isRunning());
    }

    @Test
    void restoresInterruptStatusWhenGracefulWaitIsInterrupted() throws Exception {
        final int port = availablePort();
        final InventoryGrpcServerLifecycle lifecycle = lifecycle(service(), port, true, 5_000L);
        lifecycle.start();
        track(openOrderStream(port));

        Thread.currentThread().interrupt();
        try {
            lifecycle.stop();
            assertTrue(Thread.interrupted());
        } finally {
            Thread.interrupted();
        }
    }

    private InventoryGrpcServerLifecycle lifecycle(
            final InventoryGrpcService service, final int port, final boolean tcpNoDelay, final long waitMillis) {
        final InventoryGrpcServerLifecycle lifecycle =
                new InventoryGrpcServerLifecycle(service, port, tcpNoDelay, waitMillis);
        lifecycles.add(lifecycle);
        return lifecycle;
    }

    private ManagedChannel track(final ManagedChannel channel) {
        channels.add(channel);
        return channel;
    }

    private Server track(final Server server) {
        servers.add(server);
        return server;
    }

    private static ManagedChannel openOrderStream(final int port) throws InterruptedException {
        final ManagedChannel channel = NettyChannelBuilder.forAddress("localhost", port).usePlaintext().build();
        final CountDownLatch eventReceived = new CountDownLatch(1);
        final StreamObserver<OrderCommand> requests = InventoryServiceGrpc.newStub(channel).streamOrders(
                new StreamObserver<>() {
                    @Override
                    public void onNext(final OrderEvent event) {
                        eventReceived.countDown();
                    }

                    @Override
                    public void onError(final Throwable throwable) {
                        eventReceived.countDown();
                    }

                    @Override
                    public void onCompleted() {
                        eventReceived.countDown();
                    }
                });
        requests.onNext(OrderCommand.newBuilder().setCommandId("open-stream").build());
        assertTrue(eventReceived.await(2, TimeUnit.SECONDS));
        return channel;
    }

    private static int availablePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static InventoryGrpcService service() {
        final Clock clock = Clock.systemUTC();
        final InventoryStore store = new InMemoryInventoryStore(new IdempotencyTracker(Duration.ofMinutes(5), clock), clock);
        final ShardIdentity identity = new ShardIdentity("inventory-0", "inventory", 0, 3, "localhost", 9091);
        final InventoryProductMapper productMapper = new InventoryProductMapper(identity);
        final InventoryRpcMetrics metrics = new InventoryRpcMetrics(new SimpleMeterRegistry(), identity.instanceId());
        final InventoryMutationDispatcher dispatcher = new InventoryMutationDispatcher(
                store, productMapper, new InventoryMutationOutcomeMapper(productMapper), metrics);
        return new InventoryGrpcService(
                dispatcher,
                metrics,
                new InventoryReplenishmentStream(dispatcher, metrics, identity),
                new InventoryOrderStream(dispatcher, metrics, identity),
                new InventoryMultiplexedStream(dispatcher, metrics, identity));
    }
}