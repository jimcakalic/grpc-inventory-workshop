package com.workshop.inventory.client;

import com.workshop.grpc.inventory.proto.InventoryServiceGrpc;
import com.workshop.grpc.inventory.proto.ListProductsRequest;
import com.workshop.grpc.inventory.proto.ProductRecord;
import com.workshop.inventory.client.multiplex.CorrelatedFrame;
import com.workshop.transport.telemetry.GrpcTransportMetrics;
import io.micrometer.core.instrument.Counter;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Owns the inventory channel, discovery providers, and correlated bidirectional gRPC session.
 */
@SuppressWarnings("PMD.DoNotUseThreads")
@Component
public final class InventoryClientTransportLifecycle implements SmartLifecycle {

    private final ManagedChannel registryChannel;
    private final ScheduledExecutorService scheduler;
    private final InventoryClientSettings settings;
    private final Clock clock;
    private final Counter timeoutCounter;
    private final GrpcTransportMetrics transportMetrics;
    private final ReconnectBackoffFactory backoffFactory;
    private final InventoryGrpcProviderRegistration providers;
    private final InventoryChannelFactory channelFactory;
    private final AtomicBoolean running;
    private final AtomicBoolean starting;
    private final AtomicReference<ManagedChannel> inventoryChannel;
    private final AtomicReference<InventoryServiceGrpc.InventoryServiceStub> inventoryStub;
    private InventoryClientSessions sessions;

    /**
     * Creates the client transport lifecycle with externally managed registry resources.
     *
     * @param registryChannel shared registry channel
     * @param scheduler virtual-thread scheduler for discovery and reconnects
     * @param settings validated discovery and shard-routing properties
     * @param channelFactory inventory channel factory
     * @param clock frame deadline time source
     * @param timeoutCounter Micrometer frame timeout counter
     * @param backoffFactory creates per-loop jittered reconnect policies
     */
    public InventoryClientTransportLifecycle(
            final ManagedChannel registryChannel,
            final ScheduledExecutorService scheduler,
            final InventoryClientSettings settings,
            final InventoryChannelFactory channelFactory,
            final Clock clock,
            final Counter timeoutCounter,
            final ReconnectBackoffFactory backoffFactory) {
        this(registryChannel, scheduler, settings, channelFactory, clock,
                Objects.requireNonNull(timeoutCounter, "timeoutCounter must not be null"), null, backoffFactory);
    }

    /**
     * Creates the Spring-managed client transport with shared frame and RPC SLI metrics.
     *
     * @param registryChannel shared registry channel
     * @param scheduler scheduler for discovery, frame deadlines, and reconnects
     * @param settings validated discovery and shard-routing properties
     * @param channelFactory inventory channel factory
     * @param clock frame deadline time source
     * @param transportMetrics shared transport SLI recorder
     * @param backoffFactory creates per-loop jittered reconnect policies
     */
    @Autowired
    public InventoryClientTransportLifecycle(
            final ManagedChannel registryChannel,
            final ScheduledExecutorService scheduler,
            final InventoryClientSettings settings,
            final InventoryChannelFactory channelFactory,
            final Clock clock,
            final GrpcTransportMetrics transportMetrics,
            final ReconnectBackoffFactory backoffFactory) {
        this(registryChannel, scheduler, settings, channelFactory, clock, null,
                Objects.requireNonNull(transportMetrics, "transportMetrics must not be null"), backoffFactory);
    }

    private InventoryClientTransportLifecycle(
            final ManagedChannel registryChannel,
            final ScheduledExecutorService scheduler,
            final InventoryClientSettings settings,
            final InventoryChannelFactory channelFactory,
            final Clock clock,
            final Counter timeoutCounter,
            final GrpcTransportMetrics transportMetrics,
            final ReconnectBackoffFactory backoffFactory) {
        this.registryChannel = Objects.requireNonNull(registryChannel, "registryChannel must not be null");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
        this.settings = Objects.requireNonNull(settings, "settings must not be null");
        this.channelFactory = Objects.requireNonNull(channelFactory, "channelFactory must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.timeoutCounter = timeoutCounter;
        this.transportMetrics = transportMetrics;
        this.backoffFactory = Objects.requireNonNull(backoffFactory, "backoffFactory must not be null");
        this.providers = new InventoryGrpcProviderRegistration(registryChannel, scheduler, backoffFactory);
        this.running = new AtomicBoolean();
        this.starting = new AtomicBoolean();
        this.inventoryChannel = new AtomicReference<>();
        this.inventoryStub = new AtomicReference<>();
    }

    /**
     * Registers explicit resolver and load-balancer providers, creates the channel, and opens a bidi session.
     */
    @Override
    public void start() {
        if (!running.get() && starting.compareAndSet(false, true)) {
            try {
                providers.register();
                final ManagedChannel channel = channelFactory.open("inventory:///" + settings.serviceName());
                inventoryChannel.set(channel);
                inventoryStub.set(InventoryServiceGrpc.newStub(channel));
                sessions = new InventoryClientSessions(
                        new InventoryClientShardSessionFactory(channel, scheduler, settings, backoffFactory),
                        settings,
                        scheduler,
                        clock,
                        timeoutCounter,
                        transportMetrics);
                sessions.start();
                running.set(true);
            } catch (IllegalStateException | IllegalArgumentException exception) {
                if (sessions != null) {
                    sessions.stop();
                }
                closeChannel();
                providers.deregister();
                throw new IllegalStateException("Unable to start inventory client transport", exception);
            } finally {
                starting.set(false);
            }
        }
    }

    /**
     * Sends one protobuf request frame and returns the future completed by its correlation response.
     *
     * @param frame request memento
     * @return future for the matching response frame
     */
    public CompletableFuture<CorrelatedFrame> send(final CorrelatedFrame frame) {
        final CompletableFuture<CorrelatedFrame> result;
        if (running.get()) {
            result = sessions.send(frame);
        } else {
            result = CompletableFuture.failedFuture(new IllegalStateException("Inventory client transport is not running"));
        }
        return result;
    }

    /**
     * Sends one protobuf request frame with a caller-selected deadline.
     *
     * @param frame request memento
     * @param timeout deadline for the matching response
     * @return future for the matching response frame
     */
    public CompletableFuture<CorrelatedFrame> send(final CorrelatedFrame frame, final Duration timeout) {
        final CompletableFuture<CorrelatedFrame> result;
        if (running.get()) {
            result = sessions.send(frame, timeout);
        } else {
            result = CompletableFuture.failedFuture(new IllegalStateException("Inventory client transport is not running"));
        }
        return result;
    }

    /**
     * Starts one shard-aware server-streamed product list request.
     *
     * @param request prefix query
     * @param responseObserver product snapshot observer
     */
    public void listProducts(
            final ListProductsRequest request,
            final StreamObserver<ProductRecord> responseObserver) {
        final InventoryServiceGrpc.InventoryServiceStub stub = inventoryStub.get();
        if (running.get()) {
            stub.listProducts(request, responseObserver);
        } else {
            responseObserver.onError(Status.UNAVAILABLE.withDescription("Inventory client transport is not running")
                    .asRuntimeException());
        }
    }

    /**
     * Stops the session and channel, fails in-flight callers, and deregisters custom gRPC providers.
     */
    @Override
    public void stop() {
        if (running.compareAndSet(true, false)) {
            sessions.stop();
            closeChannel();
            providers.deregister();
        }
    }

    /**
     * Stops client transport before signaling Spring that shutdown is complete.
     *
     * @param callback Spring lifecycle completion callback
     */
    @Override
    public void stop(final Runnable callback) {
        stop();
        callback.run();
    }

    /**
     * Reports whether this client transport is active.
     *
     * @return true while the channel and session are owned
     */
    @Override
    public boolean isRunning() {
        return running.get();
    }

    /**
     * Starts the client transport automatically with the application context.
     *
     * @return true
     */
    @Override
    public boolean isAutoStartup() {
        return true;
    }

    /**
     * Starts the channel before the dashboard polling lifecycle.
     *
     * @return lifecycle phase value
     */
    @Override
    public int getPhase() {
        return 0;
    }


    private void closeChannel() {
        final ManagedChannel channel = inventoryChannel.getAndSet(null);
        if (channel != null) {
            channel.shutdown();
            try {
                if (!channel.awaitTermination(3, TimeUnit.SECONDS)) {
                    channel.shutdownNow();
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                channel.shutdownNow();
            }
        }
    }

}