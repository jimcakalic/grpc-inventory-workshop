package com.workshop.inventory.client;

import com.workshop.grpc.inventory.proto.ListProductsRequest;
import com.workshop.grpc.inventory.proto.ProductRecord;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Periodically refreshes a shard-aware gRPC product stream and publishes changed snapshots to SSE clients.
 */
@SuppressWarnings({"PMD.DoNotUseThreads", "PMD.GuardLogStatement"})
@Component
public final class InventorySnapshotPollingLifecycle implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(InventorySnapshotPollingLifecycle.class);

    private final InventoryClientTransportLifecycle transport;
    private final InventorySnapshotFeed snapshotFeed;
    private final ScheduledExecutorService scheduler;
    private final long pollInterval;
    private final AtomicBoolean running;
    private final AtomicBoolean pollInFlight;
    private final AtomicReference<ClientCallStreamObserver<ListProductsRequest>> activeCall;
    private ScheduledFuture<?> pollingTask;

    /**
     * Creates the dashboard polling lifecycle using the client-owned gRPC channel.
     *
     * @param transport inventory gRPC transport lifecycle
     * @param snapshotFeed SSE snapshot feed
     * @param scheduler shared virtual-thread scheduler
     * @param pollInterval list refresh interval
     */
    public InventorySnapshotPollingLifecycle(
            final InventoryClientTransportLifecycle transport,
            final InventorySnapshotFeed snapshotFeed,
            final ScheduledExecutorService scheduler,
            @Value("${grpc.client.snapshot-poll-interval-ms:3000}") final long pollInterval) {
        this.transport = Objects.requireNonNull(transport, "transport must not be null");
        this.snapshotFeed = Objects.requireNonNull(snapshotFeed, "snapshotFeed must not be null");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
        if (pollInterval <= 0) {
            throw new IllegalArgumentException("pollInterval must be positive");
        }
        this.pollInterval = pollInterval;
        this.running = new AtomicBoolean();
        this.pollInFlight = new AtomicBoolean();
        this.activeCall = new AtomicReference<>();
    }

    /**
     * Starts repeated shard-aware product listing for active dashboard subscribers.
     */
    @Override
    public void start() {
        if (running.compareAndSet(false, true)) {
            pollingTask = scheduler.scheduleAtFixedRate(
                    this::poll,
                    0L,
                    pollInterval,
                    TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Cancels scheduled and active product streams before the channel lifecycle stops.
     */
    @Override
    public void stop() {
        if (running.compareAndSet(true, false)) {
            if (pollingTask != null) {
                pollingTask.cancel(false);
            }
            final ClientCallStreamObserver<ListProductsRequest> call = activeCall.getAndSet(null);
            if (call != null) {
                call.cancel("Dashboard polling stopped", null);
            }
            pollInFlight.set(false);
        }
    }

    /**
     * Stops polling before signaling Spring that shutdown is complete.
     *
     * @param callback Spring lifecycle completion callback
     */
    @Override
    public void stop(final Runnable callback) {
        stop();
        callback.run();
    }

    /**
     * Reports whether this polling lifecycle is active.
     *
     * @return true while list refreshes are scheduled
     */
    @Override
    public boolean isRunning() {
        return running.get();
    }

    /**
     * Starts polling automatically after the gRPC transport lifecycle.
     *
     * @return true
     */
    @Override
    public boolean isAutoStartup() {
        return true;
    }

    /**
     * Orders dashboard polling after channel and provider startup.
     *
     * @return lifecycle phase value
     */
    @Override
    public int getPhase() {
        return 10;
    }

    private void poll() {
        if (running.get() && pollInFlight.compareAndSet(false, true)) {
            try {
                transport.listProducts(
                        ListProductsRequest.getDefaultInstance(),
                        new ClientResponseObserver<ListProductsRequest, ProductRecord>() {
                    @Override
                    public void beforeStart(final ClientCallStreamObserver<ListProductsRequest> requestStream) {
                        activeCall.set(requestStream);
                    }

                    @Override
                    public void onNext(final ProductRecord snapshot) {
                        if (running.get()) {
                            snapshotFeed.publish(snapshot);
                        }
                    }

                    @Override
                    public void onError(final Throwable throwable) {
                        activeCall.set(null);
                        pollInFlight.set(false);
                        LOG.warn("Dashboard snapshot refresh interrupted: {}", Status.fromThrowable(throwable)
                                .getDescription());
                    }

                    @Override
                    public void onCompleted() {
                        activeCall.set(null);
                        pollInFlight.set(false);
                    }
                });
            } catch (IllegalStateException | StatusRuntimeException exception) {
                pollInFlight.set(false);
                LOG.warn("Dashboard snapshot refresh could not start: {}", exception.getMessage());
            }
        }
    }
}