package com.workshop.inventory.client;

import io.grpc.ManagedChannel;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Creates explicitly owned registry transport and virtual-thread scheduling resources for the client.
 */
@Configuration(proxyBeanMethods = false)
public class InventoryClientConfiguration {

    /**
     * Creates the stateless bean factory whose resources are managed by the Spring context.
     */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public InventoryClientConfiguration() {
    }

    /**
     * Builds the shared plaintext channel to the registry service.
     *
     * @param host registry host
     * @param port registry gRPC port
     * @return managed registry channel
     */
    @Bean(destroyMethod = "shutdown")
    public ManagedChannel registryChannel(
            @Value("${grpc.registry.host:localhost}") final String host,
            @Value("${grpc.registry.port:9090}") final int port) {
        return NettyChannelBuilder.forAddress(host, port).usePlaintext().build();
    }

    /**
     * Provides the reconnect scheduler shared by registry resolution and client stream lifecycles.
     *
     * @return virtual-thread scheduled executor
     */
    @Bean(destroyMethod = "shutdownNow")
    @SuppressWarnings("PMD.DoNotUseThreads")
    public ScheduledExecutorService inventoryClientScheduler() {
        return Executors.newSingleThreadScheduledExecutor(
                Thread.ofVirtual().name("inventory-client-scheduler-", 0).factory());
    }

    /**
     * Creates validated discovery and shard-routing properties for the client transport.
     *
     * @param serviceName registry service name
     * @param instanceIdPrefix registry pod identity prefix
     * @param totalShards number of inventory partitions
     * @param reconnectDelay reconnect interval in milliseconds
     * @return validated client settings
     */
    @Bean
    public InventoryClientSettings inventoryClientSettings(
            @Value("${grpc.client.service-name:inventory}") final String serviceName,
            @Value("${grpc.client.instance-id-prefix:inventory-}") final String instanceIdPrefix,
            @Value("${grpc.client.total-shards:3}") final int totalShards,
            @Value("${grpc.client.reconnect-delay-ms:1000}") final long reconnectDelay) {
        return new InventoryClientSettings(serviceName, instanceIdPrefix, totalShards, reconnectDelay);
    }
}