package com.workshop.inventory.server.config;

import com.workshop.inventory.server.domain.IdempotencyTracker;
import com.workshop.inventory.server.domain.InMemoryInventoryStore;
import com.workshop.inventory.server.domain.InventoryStore;
import com.workshop.inventory.server.grpc.InventoryMutationOutcomeMapper;
import com.workshop.inventory.server.grpc.InventoryProductMapper;
import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import com.workshop.inventory.server.registration.ShardIdentity;
import io.grpc.ManagedChannel;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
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
     * @return thread-safe inventory store
     */
    @Bean
    public InventoryStore inventoryStore(final IdempotencyTracker tracker, final Clock clock) {
        return new InMemoryInventoryStore(tracker, clock);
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
     * Creates an explicitly managed plaintext channel to the registry service.
     *
     * @param host registry host
     * @param port registry gRPC port
     * @return registry transport channel
     */
    @Bean(destroyMethod = "shutdown")
    public ManagedChannel registryChannel(
            @Value("${grpc.registry.host:localhost}") final String host,
            @Value("${grpc.registry.port:9090}") final int port) {
        return NettyChannelBuilder.forAddress(host, port).usePlaintext().build();
    }
}