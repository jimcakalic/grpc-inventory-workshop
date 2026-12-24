package com.workshop.inventory.client;

import com.workshop.grpc.common.routing.ShardAwareLoadBalancer;
import com.workshop.inventory.client.multiplex.CorrelatedFrame;
import io.grpc.ManagedChannel;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Consumer;

/**
 * Builds one instance-pinned session for a configured inventory shard.
 */
@SuppressWarnings("PMD.DoNotUseThreads")
public final class InventoryClientShardSessionFactory {

    private final ManagedChannel channel;
    private final ScheduledExecutorService scheduler;
    private final InventoryClientSettings settings;
    private final ReconnectBackoffFactory backoffFactory;

    /**
     * Creates a shard-session factory with the shared inventory channel and validated topology settings.
     *
     * @param channel inventory channel using {@link ShardAwareLoadBalancer}
     * @param scheduler shared reconnect scheduler
     * @param settings validated client configuration
     * @param backoffFactory creates per-session reconnect policies
     */
    public InventoryClientShardSessionFactory(
            final ManagedChannel channel,
            final ScheduledExecutorService scheduler,
            final InventoryClientSettings settings,
            final ReconnectBackoffFactory backoffFactory) {
        this.channel = Objects.requireNonNull(channel, "channel must not be null");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
        this.settings = Objects.requireNonNull(settings, "settings must not be null");
        this.backoffFactory = Objects.requireNonNull(backoffFactory, "backoffFactory must not be null");
    }

    /**
     * Creates a bidi session pinned to the target shard's registered instance id.
     *
     * @param shardId zero-based target partition
     * @param inboundFrame response callback
     * @param sessionFailure failure callback for the target shard
     * @return configured shard session
     */
    public InventoryClientShardSession create(
            final int shardId,
            final Consumer<CorrelatedFrame> inboundFrame,
            final Consumer<Throwable> sessionFailure) {
        if (shardId < 0 || shardId >= settings.totalShards()) {
            throw new IllegalArgumentException("shardId must be in [0, totalShards)");
        }
        return new InventoryClientShardSession(
                channel,
                scheduler,
                settings.instanceIdPrefix() + shardId,
                backoffFactory.create(),
                inboundFrame,
                sessionFailure);
    }
}