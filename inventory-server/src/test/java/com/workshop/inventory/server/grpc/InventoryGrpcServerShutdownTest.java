package com.workshop.inventory.server.grpc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.grpc.Server;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class InventoryGrpcServerShutdownTest {

    @Test
    void validatesShutdownResourcesAndWaitDuration() {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);

        assertThrows(NullPointerException.class, () -> new InventoryGrpcServerShutdown(null, executor, 10));
        assertThrows(NullPointerException.class, () -> new InventoryGrpcServerShutdown(server, null, 10));
        assertThrows(IllegalArgumentException.class, () -> new InventoryGrpcServerShutdown(server, executor, 0));
        new InventoryGrpcServerShutdown(server, executor, 10);
        verifyNoInteractions(server, executor);
    }

    @Test
    void shutsDownExecutorOnlyAfterGracefulServerTermination() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(true);

        assertFalse(new InventoryGrpcServerShutdown(server, executor, 10).stop());

        final InOrder order = inOrder(server, executor);
        order.verify(server).shutdown();
        order.verify(server).awaitTermination(10, TimeUnit.MILLISECONDS);
        order.verify(server).isTerminated();
        order.verify(executor).shutdown();
        order.verify(executor).awaitTermination(10, TimeUnit.MILLISECONDS);
    }

    @Test
    void forcesServerTerminationBeforeClosingExecutor() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(false, true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(true);

        assertFalse(new InventoryGrpcServerShutdown(server, executor, 10).stop());

        final InOrder order = inOrder(server, executor);
        order.verify(server).shutdown();
        order.verify(server).awaitTermination(10, TimeUnit.MILLISECONDS);
        order.verify(server).shutdownNow();
        order.verify(server).awaitTermination(10, TimeUnit.MILLISECONDS);
        order.verify(server).isTerminated();
        order.verify(executor).shutdown();
    }

    @Test
    void reportsAnInterruptPresentBeforeShutdown() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(true);
        Thread.currentThread().interrupt();
        try {
            assertTrue(new InventoryGrpcServerShutdown(server, executor, 10).stop());
            assertFalse(Thread.currentThread().isInterrupted());
            verify(server).shutdownNow();
            verify(server).awaitTermination(10, TimeUnit.MILLISECONDS);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void forcesTerminationAndReportsInterruptionDuringGracefulWait() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(10, TimeUnit.MILLISECONDS))
                .thenThrow(new InterruptedException())
                .thenReturn(true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(true);

        assertTrue(new InventoryGrpcServerShutdown(server, executor, 10).stop());

        final InOrder order = inOrder(server);
        order.verify(server).shutdown();
        order.verify(server).awaitTermination(10, TimeUnit.MILLISECONDS);
        order.verify(server).shutdownNow();
        order.verify(server).awaitTermination(10, TimeUnit.MILLISECONDS);
    }

    @Test
    void retriesForcedTerminationAfterAnInterruption() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(10, TimeUnit.MILLISECONDS))
                .thenReturn(false)
                .thenThrow(new InterruptedException())
                .thenReturn(false);
        when(server.isTerminated()).thenReturn(false);

        assertTrue(new InventoryGrpcServerShutdown(server, executor, 10).stop());

        verify(server, times(3)).awaitTermination(10, TimeUnit.MILLISECONDS);
        verifyNoInteractions(executor);
    }

    @Test
    void leavesExecutorAvailableWhenServerTerminationCannotBeConfirmed() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(false);
        when(server.isTerminated()).thenReturn(false);

        assertFalse(new InventoryGrpcServerShutdown(server, executor, 10).stop());

        verify(server).shutdownNow();
        verifyNoInteractions(executor);
    }

    @Test
    void forcesExecutorTerminationAfterItsGracePeriod() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(false, true);

        assertFalse(new InventoryGrpcServerShutdown(server, executor, 10).stop());

        final InOrder order = inOrder(server, executor);
        order.verify(server).isTerminated();
        order.verify(executor).shutdown();
        order.verify(executor).awaitTermination(10, TimeUnit.MILLISECONDS);
        order.verify(executor).shutdownNow();
        order.verify(executor).awaitTermination(10, TimeUnit.MILLISECONDS);
    }

    @Test
    void reportsExecutorInterruptionAndContinuesForcedTermination() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(10, TimeUnit.MILLISECONDS))
                .thenThrow(new InterruptedException())
                .thenReturn(true);

        assertTrue(new InventoryGrpcServerShutdown(server, executor, 10).stop());

        verify(executor).shutdownNow();
        verify(executor, times(2)).awaitTermination(10, TimeUnit.MILLISECONDS);
    }

    @Test
    void handlesExecutorTimeoutAndRepeatedInterruption() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(10, TimeUnit.MILLISECONDS))
                .thenReturn(false)
                .thenThrow(new InterruptedException())
                .thenReturn(false);

        assertTrue(new InventoryGrpcServerShutdown(server, executor, 10).stop());

        verify(executor, times(2)).shutdownNow();
        verify(executor, times(3)).awaitTermination(10, TimeUnit.MILLISECONDS);
    }

    @Test
    void completesAfterExecutorRemainsUnterminatedFollowingForcedShutdown() throws InterruptedException {
        final Server server = mock(Server.class);
        final ExecutorService executor = mock(ExecutorService.class);
        when(server.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(true);
        when(server.isTerminated()).thenReturn(true);
        when(executor.awaitTermination(10, TimeUnit.MILLISECONDS)).thenReturn(false, false);

        assertFalse(new InventoryGrpcServerShutdown(server, executor, 10).stop());

        verify(executor).shutdownNow();
        verify(executor, times(2)).awaitTermination(10, TimeUnit.MILLISECONDS);
    }
}