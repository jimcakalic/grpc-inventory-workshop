package com.workshop.transport.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.workshop.transport.security.GrpcTlsContexts;
import io.grpc.BindableService;
import io.grpc.ServerServiceDefinition;
import java.io.IOException;
import java.net.ServerSocket;
import org.junit.jupiter.api.Test;

/** Verifies the reusable Netty SmartLifecycle start/stop behavior without fixed network ports. */
class GrpcServerLifecycleTest {

    @Test
    void startsAndStopsIdempotentlyOnAnAvailablePort() throws IOException {
        final GrpcServerLifecycle lifecycle = lifecycle(availablePort());
        assertTrue(lifecycle.isAutoStartup());
        assertEquals(17, lifecycle.getPhase());
        assertFalse(lifecycle.isRunning());
        lifecycle.start();
        assertTrue(lifecycle.isRunning());
        lifecycle.start();
        lifecycle.stop(() -> assertFalse(lifecycle.isRunning()));
        lifecycle.stop();
    }

    @Test
    void validatesLifecycleConfigurationAndCallback() {
        final BindableService service = testService();
        assertThrows(NullPointerException.class, () -> new GrpcServerLifecycle(
                null, "test", 1234, true, 10, 0, new GrpcTlsContexts()));
        assertThrows(IllegalArgumentException.class, () -> new GrpcServerLifecycle(
                service, " ", 1234, true, 10, 0, new GrpcTlsContexts()));
        assertThrows(IllegalArgumentException.class, () -> new GrpcServerLifecycle(
                service, null, 1234, true, 10, 0, new GrpcTlsContexts()));
        assertThrows(IllegalArgumentException.class, () -> new GrpcServerLifecycle(
                service, "test", -1, true, 10, 0, new GrpcTlsContexts()));
        assertThrows(IllegalArgumentException.class, () -> new GrpcServerLifecycle(
                service, "test", 65_536, true, 10, 0, new GrpcTlsContexts()));
        assertThrows(IllegalArgumentException.class, () -> new GrpcServerLifecycle(
                service, "test", 1234, true, 0, 0, new GrpcTlsContexts()));
        assertThrows(NullPointerException.class, () -> new GrpcServerLifecycle(
                service, "test", 1234, true, 10, 0, null));
        assertThrows(NullPointerException.class, () -> lifecycle(1234).stop(null));
    }

    @Test
    void cleansUpFailedBindForRestartableLifecycle() throws IOException {
        final int port = availablePort();
        try (ServerSocket socket = new ServerSocket(port)) {
            final GrpcServerLifecycle lifecycle = lifecycle(port);
            assertThrows(IllegalStateException.class, lifecycle::start);
            assertFalse(lifecycle.isRunning());
        }
    }

    @Test
    void restoresInterruptStatusAfterTransportShutdown() throws IOException {
        final GrpcServerLifecycle lifecycle = lifecycle(availablePort());
        lifecycle.start();
        Thread.currentThread().interrupt();
        try {
            lifecycle.stop();
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    private static GrpcServerLifecycle lifecycle(final int port) {
        return new GrpcServerLifecycle(testService(), "test", port, true, 100, 17, new GrpcTlsContexts());
    }

    private static BindableService testService() {
        return () -> ServerServiceDefinition.builder("test.Service").build();
    }

    private static int availablePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}