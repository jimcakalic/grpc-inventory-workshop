package com.workshop.inventory.client;

import com.workshop.grpc.inventory.proto.StreamFrame;
import com.workshop.inventory.client.multiplex.CorrelatedFrame;
import com.workshop.transport.client.StreamFrameMultiplexer;
import com.workshop.transport.telemetry.GrpcTransportMetrics;
import io.micrometer.core.instrument.Counter;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Owns the client multiplexer and one correlated stream per inventory shard.
 */
@SuppressWarnings("PMD.DoNotUseThreads")
public final class InventoryClientSessions {

    private final InventoryClientShardSessionFactory sessionFactory;
    private final InventoryClientSettings settings;
    private final ConcurrentMap<Integer, InventoryClientShardSession> sessions;
    private final AtomicBoolean running;
    private final AtomicBoolean started;
    private final StreamFrameMultiplexer<CorrelatedFrame> multiplexer;

    /**
     * Creates the session group with its per-shard factory and topology settings.
     *
     * @param sessionFactory shard session factory
     * @param settings validated client settings
     */
    public InventoryClientSessions(
            final InventoryClientShardSessionFactory sessionFactory,
            final InventoryClientSettings settings,
            final ScheduledExecutorService scheduler,
            final Clock clock,
            final Counter timeoutCounter) {
        this(sessionFactory, settings, scheduler, clock, Objects.requireNonNull(timeoutCounter, "timeoutCounter must not be null"), null);
    }

    /**
     * Creates the session group with shared transport metrics for package-local lifecycle wiring.
     *
     * @param sessionFactory shard session factory
     * @param settings validated client settings
     * @param scheduler frame deadline scheduler
     * @param clock frame deadline time source
     * @param timeoutCounter legacy client timeout counter, null when shared transport metrics are used
     * @param transportMetrics shared transport metrics, null when the legacy counter is used
     */
    @SuppressWarnings("PMD.CommentDefaultAccessModifier")
    InventoryClientSessions(
            final InventoryClientShardSessionFactory sessionFactory,
            final InventoryClientSettings settings,
            final ScheduledExecutorService scheduler,
            final Clock clock,
            final Counter timeoutCounter,
            final GrpcTransportMetrics transportMetrics) {
        if ((timeoutCounter == null) == (transportMetrics == null)) {
            throw new IllegalArgumentException("exactly one frame metrics recorder is required");
        }
        this.sessionFactory = Objects.requireNonNull(sessionFactory, "sessionFactory must not be null");
        this.settings = Objects.requireNonNull(settings, "settings must not be null");
        this.sessions = new ConcurrentHashMap<>();
        this.running = new AtomicBoolean();
        this.started = new AtomicBoolean();
        this.multiplexer = timeoutCounter != null
                ? new StreamFrameMultiplexer<>(this::writeFrame, settings.maxInFlight(), scheduler, clock, timeoutCounter)
                : new StreamFrameMultiplexer<>(this::writeFrame, settings.maxInFlight(), scheduler, clock, null, transportMetrics);
    }

    /**
     * Creates the shared correlation multiplexer and starts every configured shard session.
     */
    public void start() {
        if (started.compareAndSet(false, true)) {
            try {
                for (int shardId = 0; shardId < settings.totalShards(); shardId++) {
                    final int targetShard = shardId;
                    final InventoryClientShardSession session = sessionFactory.create(
                            shardId,
                            this::completeInbound,
                            failure -> failShardRequests(targetShard, failure));
                    sessions.put(shardId, session);
                    session.start();
                }
                running.set(true);
            } catch (IllegalStateException | IllegalArgumentException exception) {
                sessions.values().forEach(InventoryClientShardSession::stop);
                sessions.clear();
                started.set(false);
                throw exception;
            }
        }
    }

    /**
     * Registers a future for the frame and sends it through its SKU-specific shard session.
     *
     * @param frame correlated protobuf request
     * @return future for the matching server response
     */
    public CompletableFuture<CorrelatedFrame> send(final CorrelatedFrame frame) {
        return send(frame, Duration.ofMillis(settings.timeoutMillis()));
    }

    /**
     * Registers and sends one frame with its explicit response deadline.
     *
     * @param frame correlated protobuf request
     * @param timeout per-frame deadline
     * @return future for the matching server response
     */
    public CompletableFuture<CorrelatedFrame> send(final CorrelatedFrame frame, final Duration timeout) {
        final CompletableFuture<CorrelatedFrame> future;
        if (running.get()) {
            future = multiplexer.send(Objects.requireNonNull(frame, "frame must not be null"), timeout);
        } else {
            future = CompletableFuture.failedFuture(new IllegalStateException("Inventory client sessions are not running"));
        }
        return future;
    }

    /**
     * Stops every shard stream and fails all pending caller futures.
     */
    public void stop() {
        if (started.compareAndSet(true, false)) {
            running.set(false);
            sessions.values().forEach(InventoryClientShardSession::stop);
            sessions.clear();
            multiplexer.failAllInFlight(new IllegalStateException("Inventory client sessions stopped"));
        }
    }

    /**
     * Writes one frame through its SKU-specific shard session and rejects missing session state.
     *
     * @param frame correlated protobuf request
     */
    @SuppressWarnings("PMD.CommentDefaultAccessModifier")
    void writeFrame(final CorrelatedFrame frame) {
        final int shardId = shardFor(frame);
        Optional.ofNullable(sessions.get(shardId))
                .orElseThrow(() -> new IllegalStateException("No inventory session exists for shard " + shardId))
                .send(frame);
    }

    private void completeInbound(final CorrelatedFrame frame) {
        multiplexer.completeInbound(frame);
    }

    private void failShardRequests(final int shardId, final Throwable failure) {
        multiplexer.failMatchingInFlight(frame -> shardFor(frame) == shardId, failure);
    }

    private int shardFor(final CorrelatedFrame correlatedFrame) {
        final StreamFrame frame = correlatedFrame.frame();
        final String sku;
        switch (frame.getPayloadCase()) {
            case RESERVE_REQUEST -> sku = frame.getReserveRequest().getSku();
            case ALLOCATE_REQUEST -> sku = frame.getAllocateRequest().getSku();
            default -> throw new IllegalArgumentException("Frame must contain a reserve or allocate request");
        }
        if (sku.isBlank()) {
            throw new IllegalArgumentException("Frame SKU must not be blank");
        }
        return Math.floorMod(sku.hashCode(), settings.totalShards());
    }
}