package com.workshop.transport.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.grpc.Server;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** Verifies the server-first shutdown order and bounded executor handling. */
class GrpcServerShutdownTest {

    @Test
    void validatesDependenciesAndWaitTime() {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        assertThrows(NullPointerException.class, () -> new GrpcServerShutdown(null, executor, 1));
        assertThrows(NullPointerException.class, () -> new GrpcServerShutdown(server, null, 1));
        assertThrows(IllegalArgumentException.class, () -> new GrpcServerShutdown(server, executor, 0));
        new GrpcServerShutdown(server, executor, 1);
        verifyNoInteractions(server, executor);
    }

    @Test
    void stopsExecutorAfterServerAndForcesBothWhenGracefulWaitExpires() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(1, TimeUnit.MILLISECONDS)).thenReturn(false, true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(1, TimeUnit.MILLISECONDS)).thenReturn(false, true);

        assertFalse(new GrpcServerShutdown(server, executor, 1).stop());

        final InOrder order = inOrder(server, executor);
        order.verify(server).shutdown();
        order.verify(server).awaitTermination(1, TimeUnit.MILLISECONDS);
        order.verify(server).shutdownNow();
        order.verify(server).awaitTermination(1, TimeUnit.MILLISECONDS);
        order.verify(server).isTerminated();
        order.verify(executor).shutdown();
        order.verify(executor).shutdownNow();
    }

    @Test
    void retainsExecutorWhenServerTerminationCannotBeConfirmed() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(1, TimeUnit.MILLISECONDS)).thenReturn(false, false);
        when(server.isTerminated()).thenReturn(false);

        assertFalse(new GrpcServerShutdown(server, executor, 1).stop());
        verifyNoInteractions(executor);
    }

    @Test
    void forcesServerShutdownWhenTheCallingThreadIsAlreadyInterrupted() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(1, TimeUnit.MILLISECONDS)).thenReturn(true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(1, TimeUnit.MILLISECONDS)).thenReturn(true);
        Thread.currentThread().interrupt();
        try {
            assertTrue(new GrpcServerShutdown(server, executor, 1).stop());
            assertFalse(Thread.currentThread().isInterrupted());
            verify(server).shutdownNow();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void recoversFromInterruptedWaitAndRestoresStatusAtTheLifecycleBoundary() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(1, TimeUnit.MILLISECONDS))
                .thenThrow(new InterruptedException())
                .thenReturn(true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(1, TimeUnit.MILLISECONDS)).thenReturn(true);

        assertTrue(new GrpcServerShutdown(server, executor, 1).stop());
        final InOrder order = inOrder(server);
        order.verify(server).shutdown();
        order.verify(server).awaitTermination(1, TimeUnit.MILLISECONDS);
        order.verify(server).shutdownNow();
        order.verify(server).awaitTermination(1, TimeUnit.MILLISECONDS);
    }

    @Test
    void retriesForcedServerTerminationAfterInterruption() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(1, TimeUnit.MILLISECONDS))
                .thenReturn(false)
                .thenThrow(new InterruptedException())
                .thenReturn(false);
        when(server.isTerminated()).thenReturn(false);

        assertTrue(new GrpcServerShutdown(server, executor, 1).stop());
        verify(server, org.mockito.Mockito.times(2)).shutdownNow();
        verifyNoInteractions(executor);
    }

    @Test
    void completesForcedServerWaitAfterAnInterruption() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(1, TimeUnit.MILLISECONDS))
                .thenReturn(false)
                .thenThrow(new InterruptedException())
                .thenReturn(true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(1, TimeUnit.MILLISECONDS)).thenReturn(true);

        assertTrue(new GrpcServerShutdown(server, executor, 1).stop());
    }

    @Test
    void stopsExecutorAfterTimeoutAndHandlesRepeatedExecutorInterruption() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(1, TimeUnit.MILLISECONDS)).thenReturn(true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(1, TimeUnit.MILLISECONDS))
                .thenThrow(new InterruptedException())
                .thenThrow(new InterruptedException());

        assertTrue(new GrpcServerShutdown(server, executor, 1).stop());
        verify(executor).shutdownNow();
    }

    @Test
    void recordsExecutorTimeoutAfterInterruptedShutdown() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(1, TimeUnit.MILLISECONDS)).thenReturn(true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(1, TimeUnit.MILLISECONDS))
                .thenThrow(new InterruptedException())
                .thenReturn(false);

        assertTrue(new GrpcServerShutdown(server, executor, 1).stop());
    }

    @Test
    void logsWhenForcedExecutorTerminationTimesOut() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(1, TimeUnit.MILLISECONDS)).thenReturn(true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(1, TimeUnit.MILLISECONDS)).thenReturn(false, false);

        assertFalse(new GrpcServerShutdown(server, executor, 1).stop());
        verify(executor).shutdownNow();
    }
}