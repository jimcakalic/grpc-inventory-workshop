package com.workshop.inventory.server.config;

import com.workshop.inventory.server.domain.IdempotencyTracker;
import com.workshop.inventory.server.domain.InMemoryInventoryStore;
import com.workshop.inventory.server.domain.InventoryMutationAdmission;
import com.workshop.inventory.server.domain.InventorySnapshotJournal;
import com.workshop.inventory.server.domain.InventoryStore;
import com.workshop.inventory.server.domain.PersistentInventoryStore;
import com.workshop.inventory.server.grpc.InventoryMutationOutcomeMapper;
import com.workshop.inventory.server.grpc.InventoryProductMapper;
import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import com.workshop.inventory.server.registration.ShardIdentity;
import com.workshop.grpc.common.retry.JitteredExponentialBackoff;
import com.workshop.grpc.common.transport.GrpcTlsContexts;
import io.grpc.ManagedChannel;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.nio.file.Path;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires inventory state, shard identity, observability, and the registry client channel explicitly.
 */
@Configuration(proxyBeanMethods = false)
public class InventoryServerConfiguration {

    /**
     * Creates the stateless bean factory; the Spring context owns every configured resource lifecycle.
     */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public InventoryServerConfiguration() {
    }

    /**
     * Creates the UTC clock shared by the inventory store and retry tracker.
     *
     * @return immutable system clock
     */
    @Bean
    public Clock inventoryClock() {
        return Clock.systemUTC();
    }

    /**
     * Creates a bounded-retention command idempotency tracker.
     *
     * @param clock shared timestamp source
     * @param retentionMillis deduplication retention in milliseconds
     * @return thread-safe retry tracker
     */
    @Bean
    public IdempotencyTracker idempotencyTracker(
            final Clock clock,
            @Value("${grpc.inventory.idempotency-retention-ms:300000}") final long retentionMillis) {
        return new IdempotencyTracker(Duration.ofMillis(retentionMillis), clock);
    }

    /**
     * Creates the shard-local inventory domain store.
     *
     * @param tracker mutation retry tracker
     * @param clock shared timestamp source
     * @param durable whether to persist local shard snapshots
     * @param journalPath local snapshot path when persistence is enabled
     * @return thread-safe inventory store
     */
    @Bean
    public InventoryStore inventoryStore(
            final IdempotencyTracker tracker,
            final Clock clock,
            @Value("${grpc.inventory.persistence.enabled:false}") final boolean durable,
            @Value("${grpc.inventory.persistence.path:./data/inventory-${grpc.inventory.shard-id:0}.properties}")
                    final String journalPath) {
        final InMemoryInventoryStore inMemory = new InMemoryInventoryStore(tracker, clock);
        return durable
                ? new PersistentInventoryStore(inMemory, new InventorySnapshotJournal(Path.of(journalPath)))
                : inMemory;
    }

    /**
     * Creates the shared gate used to reject mutations after shutdown draining starts.
     *
     * @return thread-safe shard mutation admission state
     */
    @Bean
    public InventoryMutationAdmission inventoryMutationAdmission() {
        return new InventoryMutationAdmission();
    }


    /**
     * Creates the registry identity advertised by this inventory shard.
     *
     * @param shardId configured zero-based shard id
     * @param totalShards configured cluster shard count
     * @param host externally reachable inventory host
     * @param port listening gRPC server port
     * @param serviceName logical registry service name
     * @return validated immutable shard identity
     */
    @Bean
    public ShardIdentity shardIdentity(
            @Value("${grpc.inventory.shard-id:0}") final int shardId,
            @Value("${grpc.inventory.total-shards:3}") final int totalShards,
            @Value("${grpc.inventory.host:localhost}") final String host,
            @Value("${grpc.server.port:9091}") final int port,
            @Value("${grpc.inventory.service-name:inventory}") final String serviceName) {
        return new ShardIdentity("inventory-" + shardId, serviceName, shardId, totalShards, host, port);
    }

    /**
     * Creates the protobuf mapper carrying this shard's pod identity.
     *
     * @param identity registered shard identity
     * @return product mapper
     */
    @Bean
    public InventoryProductMapper inventoryProductMapper(final ShardIdentity identity) {
        return new InventoryProductMapper(identity);
    }

    /**
     * Creates the transport status mapper for domain command results.
     *
     * @param productMapper protobuf product mapper
     * @return mutation outcome mapper
     */
    @Bean
    public InventoryMutationOutcomeMapper inventoryMutationOutcomeMapper(final InventoryProductMapper productMapper) {
        return new InventoryMutationOutcomeMapper(productMapper);
    }

    /**
     * Creates per-pod Micrometer metrics for inventory RPCs.
     *
     * @param registry auto-configured Micrometer registry
     * @param identity registered shard identity
     * @return RPC metrics recorder
     */
    @Bean
    public InventoryRpcMetrics inventoryRpcMetrics(final MeterRegistry registry, final ShardIdentity identity) {
        return new InventoryRpcMetrics(registry, identity.instanceId());
    }

    /**
     * Creates bounded retry pacing for registry registration reconnections.
     *
     * @param initialDelayMillis first retry delay
     * @param maximumDelayMillis retry delay cap
     * @param jitterFraction symmetric randomization range
     * @param retryBudget number of exponential retry steps
     * @return registry reconnect policy
     */
    @Bean
    public JitteredExponentialBackoff registryReconnectBackoff(
            @Value("${grpc.registration.reconnect-initial-delay-ms:1000}") final long initialMillis,
            @Value("${grpc.registration.reconnect-max-delay-ms:30000}") final long maximumMillis,
            @Value("${grpc.registration.reconnect-jitter-fraction:0.2}") final double jitterFraction,
            @Value("${grpc.registration.reconnect-retry-budget:8}") final int retryBudget) {
        return new JitteredExponentialBackoff(
                Duration.ofMillis(initialMillis),
                Duration.ofMillis(maximumMillis),
                jitterFraction,
                retryBudget,
                () -> ThreadLocalRandom.current().nextDouble());
    }

    /**
     * Creates an explicitly managed channel to the registry using profile-selected transport security.
     *
     * @param host registry host
     * @param port registry gRPC port
     * @param tlsContexts profile-selected transport security
     * @return registry transport channel
     */
    @Bean(destroyMethod = "shutdown")
    public ManagedChannel registryChannel(
            @Value("${grpc.registry.host:localhost}") final String host,
            @Value("${grpc.registry.port:9090}") final int port,
            final GrpcTlsContexts tlsContexts) {
        return tlsContexts.configureClient(NettyChannelBuilder.forAddress(host, port)).build();
    }
}