package com.workshop.inventory.client;

import com.workshop.transport.client.NettyGrpcChannelFactory;
import com.workshop.transport.security.GrpcTlsContexts;
import io.grpc.ManagedChannel;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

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
     * Builds the shared profile-secured channel to the registry service.
     *
     * @param host registry host
     * @param port registry gRPC port
     * @param channelFactory profile-selected transport channel builder
     * @return managed registry channel
     */
    @Bean(destroyMethod = "shutdown")
    public ManagedChannel registryChannel(
            @Value("${grpc.registry.host:localhost}") final String host,
            @Value("${grpc.registry.port:9090}") final int port,
            final NettyGrpcChannelFactory channelFactory) {
        return channelFactory.openAddress(host, port);
    }

    /**
     * Creates the shared explicit Netty channel builder for profile-selected TLS.
     *
     * @param tlsContexts profile-selected TLS settings
     * @return reusable channel factory
     */
    @Bean
    public NettyGrpcChannelFactory nettyGrpcChannelFactory(final GrpcTlsContexts tlsContexts) {
        return new NettyGrpcChannelFactory(tlsContexts);
    }

    /**
     * Selects plaintext gRPC transport unless the explicit TLS profile is active.
     *
     * @return plaintext transport selection
     */
    @Bean
    @Profile("!tls")
    public GrpcTlsContexts plaintextGrpcTlsContexts() {
        return new GrpcTlsContexts();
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
     * Provides the time source used to establish and verify frame deadlines.
     *
     * @return UTC system clock
     */
    @Bean
    public Clock inventoryClientClock() {
        return Clock.systemUTC();
    }

    /**
     * Records correlated frame deadline expirations in the client Prometheus registry.
     *
     * @param meterRegistry configured Micrometer registry
     * @return client frame timeout counter
     */
    @Bean
    public Counter inventoryClientFrameTimeoutCounter(final MeterRegistry meterRegistry) {
        return meterRegistry.counter("grpc.client.frames.timeouts");
    }

    /**
     * Creates validated discovery and shard-routing properties for the client transport.
     *
     * @param serviceName registry service name
     * @param instanceIdPrefix registry pod identity prefix
     * @param totalShards number of inventory partitions
     * @param reconnectDelay reconnect interval in milliseconds
     * @param maxInFlight maximum pending correlated requests
     * @param timeoutMillis default request timeout in milliseconds
     * @param capMillis reconnect delay cap in milliseconds
     * @param jitterFraction symmetric retry jitter fraction
     * @param retryBudget number of exponential retry steps
     * @return validated client settings
     */
    @Bean
    public InventoryClientSettings inventoryClientSettings(
            @Value("${grpc.client.service-name:inventory}") final String serviceName,
            @Value("${grpc.client.instance-id-prefix:inventory-}") final String instanceIdPrefix,
            @Value("${grpc.client.total-shards:3}") final int totalShards,
            @Value("${grpc.client.reconnect-delay-ms:1000}") final long reconnectDelay,
            @Value("${grpc.client.max-in-flight:1024}") final int maxInFlight,
            @Value("${grpc.client.request-timeout-ms:10000}") final long timeoutMillis,
            @Value("${grpc.client.max-reconnect-delay-ms:30000}") final long capMillis,
            @Value("${grpc.client.reconnect-jitter-fraction:0.2}") final double jitterFraction,
            @Value("${grpc.client.reconnect-retry-budget:8}") final int retryBudget) {
        return new InventoryClientSettings(
                serviceName,
                instanceIdPrefix,
                totalShards,
                reconnectDelay,
                maxInFlight,
                timeoutMillis,
                capMillis,
                jitterFraction,
                retryBudget);
    }

    /**
     * Creates independently usable reconnect strategies from validated client settings.
     *
     * @param settings retry and topology settings
     * @return factory for resolver and per-shard backoff instances
     */
    @Bean
    public ReconnectBackoffFactory inventoryClientReconnectBackoffFactory(final InventoryClientSettings settings) {
        return new ReconnectBackoffFactory(
                Duration.ofMillis(settings.reconnectDelay()),
                Duration.ofMillis(settings.capMillis()),
                settings.jitterFraction(),
                settings.retryBudget());
    }
}