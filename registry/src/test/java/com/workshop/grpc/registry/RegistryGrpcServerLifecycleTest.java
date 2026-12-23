package com.workshop.grpc.registry;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.workshop.grpc.registry.proto.RegistryServiceGrpc;
import com.workshop.grpc.registry.proto.WatchRequest;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.stub.StreamObserver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class RegistryGrpcServerLifecycleTest {

    private RegistryGrpcServerLifecycle lifecycle;
    private ManagedChannel watcherChannel;
    private Server occupyingServer;

    @AfterEach
    void stopResources() {
        if (lifecycle != null) {
            lifecycle.stop();
        }
        if (watcherChannel != null) {
            watcherChannel.shutdownNow();
        }
        if (occupyingServer != null) {
            occupyingServer.shutdownNow();
        }
    }

    @Test
    void startsAndStopsRegistryLifecycleIdempotently() throws IOException {
        lifecycle = lifecycle(availablePort(), 1000L);
        assertTrue(lifecycle.isAutoStartup());
        assertFalse(lifecycle.isRunning());
        lifecycle.start();
        assertTrue(lifecycle.isRunning());
        lifecycle.start();
        lifecycle.stop();
        assertFalse(lifecycle.isRunning());
        lifecycle.stop();
    }

    @Test
    void cleansUpFailedBindAndRejectsInvalidTimeouts() throws IOException {
        assertThrows(IllegalArgumentException.class,
                () -> lifecycle(availablePort(), 0L, 100L));
        assertThrows(IllegalArgumentException.class, () -> lifecycle(availablePort(), 0L));
        assertThrows(IllegalArgumentException.class, () -> lifecycle(availablePort(), -1L));
        final int port = availablePort();
        occupyingServer = ServerBuilder.forPort(port)
                .addService(new GrpcRegistryService(new EndpointCatalog(new SimpleMeterRegistry())))
                .build()
                .start();
        lifecycle = lifecycle(port, 1000L);

        assertThrows(IllegalStateException.class, lifecycle::start);
        assertFalse(lifecycle.isRunning());
        lifecycle.stop();
    }

    @Test
    void cleansUpWhenReaperSchedulingFailsAfterServerStartup() throws IOException {
        lifecycle = lifecycle(availablePort(), 1L, 100L);

        assertThrows(IllegalStateException.class, lifecycle::start);

        assertFalse(lifecycle.isRunning());
        lifecycle.stop();
    }

    @Test
    void forcesTerminationWhenAWatcherKeepsTheServerActive() throws Exception {
        final int port = availablePort();
        lifecycle = lifecycle(port, 100L);
        lifecycle.start();
        openWatcher(port, 2_000L);

        lifecycle.stop();

        assertFalse(lifecycle.isRunning());
    }

    @Test
    void restoresInterruptStatusWhenGracefulShutdownIsInterrupted() throws Exception {
        final int port = availablePort();
        lifecycle = lifecycle(port, 5_000L);
        lifecycle.start();
        openWatcher(port, 2_000L);

        Thread.currentThread().interrupt();
        try {
            lifecycle.stop();
            assertTrue(Thread.interrupted());
        } finally {
            Thread.interrupted();
        }
    }

    private void openWatcher(final int port, final long timeoutMillis) throws InterruptedException {
        watcherChannel = NettyChannelBuilder.forAddress("localhost", port).usePlaintext().build();
        final CountDownLatch initialSnapshot = new CountDownLatch(1);
        RegistryServiceGrpc.newStub(watcherChannel).watchEndpoints(
                WatchRequest.newBuilder().setServiceName("inventory").build(),
                new StreamObserver<>() {
                    @Override
                    public void onNext(final com.workshop.grpc.registry.proto.EndpointSnapshot snapshot) {
                        initialSnapshot.countDown();
                    }

                    @Override
                    public void onError(final Throwable throwable) {
                        initialSnapshot.countDown();
                    }

                    @Override
                    public void onCompleted() {
                        initialSnapshot.countDown();
                    }
                });
        assertTrue(initialSnapshot.await(timeoutMillis, TimeUnit.MILLISECONDS));
    }

    private RegistryGrpcServerLifecycle lifecycle(final int port, final long shutdownWaitMillis) {
        return lifecycle(port, 6000L, shutdownWaitMillis);
    }

    private RegistryGrpcServerLifecycle lifecycle(
            final int port,
            final long heartbeatTimeoutMillis,
            final long shutdownWaitMillis) {
        final EndpointCatalog catalog = new EndpointCatalog(new SimpleMeterRegistry());
        return new RegistryGrpcServerLifecycle(
                new GrpcRegistryService(catalog), catalog, port, true, heartbeatTimeoutMillis, shutdownWaitMillis);
    }

    private static int availablePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}