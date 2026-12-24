package com.workshop.inventory.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doAnswer;

import com.workshop.grpc.common.transport.GrpcTlsContexts;
import static org.mockito.Mockito.doThrow;

import io.grpc.ManagedChannel;
import io.micrometer.core.instrument.Counter;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class InventorySnapshotPollingLifecycleTest {

    @Test
    void schedulesPollingAndStopsIdempotently() {
        final ManagedChannel registryChannel = mock(ManagedChannel.class);
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final ScheduledFuture<?> pollingTask = mock(ScheduledFuture.class);
        final AtomicReference<Runnable> scheduledPoll = new AtomicReference<>();
        doAnswer(invocation -> {
            scheduledPoll.set(invocation.getArgument(0));
            return pollingTask;
        }).when(scheduler).scheduleAtFixedRate(any(Runnable.class), eq(0L), eq(10L), eq(TimeUnit.MILLISECONDS));
        final InventoryClientTransportLifecycle transport =
                new InventoryClientTransportLifecycle(
                        registryChannel,
                        scheduler,
                        new InventoryClientSettings("inventory", "inventory-", 1, 10L),
                        new NettyInventoryChannelFactory(new GrpcTlsContexts()),
                        Clock.systemUTC(),
                        mock(Counter.class),
                        createBackoffFactory(new InventoryClientSettings("inventory", "inventory-", 1, 10L)));
        final InventorySnapshotPollingLifecycle polling =
                new InventorySnapshotPollingLifecycle(transport, new InventorySnapshotFeed(), scheduler, 10L);

        polling.start();
        polling.start();
        assertTrue(polling.isRunning());
        assertTrue(polling.isAutoStartup());
        assertTrue(polling.getPhase() > transport.getPhase());
        verify(scheduler).scheduleAtFixedRate(any(Runnable.class), eq(0L), eq(10L), eq(TimeUnit.MILLISECONDS));
        scheduledPoll.get().run();
        polling.stop();
        assertFalse(polling.isRunning());
        verify(pollingTask).cancel(false);
        polling.stop();
        scheduledPoll.get().run();
        verify(pollingTask, times(1)).cancel(false);
        transport.stop();
    }

    @Test
    void validatesDependenciesAndPollingInterval() {
        final InventoryClientSettings settings = new InventoryClientSettings("inventory", "inventory-", 1, 10L);
        final InventoryClientTransportLifecycle transport = new InventoryClientTransportLifecycle(
                mock(ManagedChannel.class),
                mock(ScheduledExecutorService.class),
                settings,
                new NettyInventoryChannelFactory(new GrpcTlsContexts()),
                Clock.systemUTC(),
                mock(Counter.class),
                createBackoffFactory(settings));
        final InventorySnapshotFeed feed = new InventorySnapshotFeed();
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        assertThrows(NullPointerException.class,
                () -> new InventorySnapshotPollingLifecycle(null, feed, scheduler, 10));
        assertThrows(NullPointerException.class,
                () -> new InventorySnapshotPollingLifecycle(transport, null, scheduler, 10));
        assertThrows(NullPointerException.class,
                () -> new InventorySnapshotPollingLifecycle(transport, feed, null, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new InventorySnapshotPollingLifecycle(transport, feed, scheduler, 0));
    }

    @Test
    void preventsOverlappingPollsCancelsActiveCallsAndHandlesStartupFailures() {
        final InventoryClientTransportLifecycle transport = mock(InventoryClientTransportLifecycle.class);
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final ScheduledFuture<?> pollingTask = mock(ScheduledFuture.class);
        final AtomicReference<Runnable> scheduledPoll = new AtomicReference<>();
        final io.grpc.stub.ClientCallStreamObserver<com.workshop.grpc.inventory.proto.ListProductsRequest> call =
                mock(io.grpc.stub.ClientCallStreamObserver.class);
        doAnswer(invocation -> {
            scheduledPoll.set(invocation.getArgument(0));
            return pollingTask;
        }).when(scheduler).scheduleAtFixedRate(any(Runnable.class), eq(0L), eq(5L), eq(TimeUnit.MILLISECONDS));
        doAnswer(invocation -> {
            final io.grpc.stub.StreamObserver<com.workshop.grpc.inventory.proto.ProductRecord> observer =
                    invocation.getArgument(1);
            ((io.grpc.stub.ClientResponseObserver<com.workshop.grpc.inventory.proto.ListProductsRequest,
                    com.workshop.grpc.inventory.proto.ProductRecord>) observer).beforeStart(call);
            return null;
        }).when(transport).listProducts(any(), any());
        final InventorySnapshotPollingLifecycle polling =
                new InventorySnapshotPollingLifecycle(transport, new InventorySnapshotFeed(), scheduler, 5L);

        polling.start();
        scheduledPoll.get().run();
        scheduledPoll.get().run();
        verify(transport, times(1)).listProducts(any(), any());
        polling.stop();
        verify(call).cancel("Dashboard polling stopped", null);
        verify(pollingTask).cancel(false);

        final ScheduledExecutorService failureScheduler = mock(ScheduledExecutorService.class);
        final AtomicReference<Runnable> failingPoll = new AtomicReference<>();
        doAnswer(invocation -> {
            failingPoll.set(invocation.getArgument(0));
            return null;
        }).when(failureScheduler).scheduleAtFixedRate(any(Runnable.class), eq(0L), eq(5L), eq(TimeUnit.MILLISECONDS));
        doThrow(new IllegalStateException("transport unavailable"))
                .when(transport).listProducts(any(), any());
        final InventorySnapshotPollingLifecycle failurePolling = new InventorySnapshotPollingLifecycle(
                transport, new InventorySnapshotFeed(), failureScheduler, 5L);
        failurePolling.start();
        failingPoll.get().run();
        failurePolling.stop();

        final ScheduledExecutorService noTaskScheduler = mock(ScheduledExecutorService.class);
        final InventorySnapshotPollingLifecycle noTaskPolling = new InventorySnapshotPollingLifecycle(
                transport, new InventorySnapshotFeed(), noTaskScheduler, 5L);
        noTaskPolling.start();
        noTaskPolling.stop();
    }

    private ReconnectBackoffFactory createBackoffFactory(final InventoryClientSettings settings) {
        return new ReconnectBackoffFactory(
                Duration.ofMillis(settings.reconnectDelay()),
                Duration.ofMillis(settings.capMillis()),
                settings.jitterFraction(),
                settings.retryBudget());
    }
}