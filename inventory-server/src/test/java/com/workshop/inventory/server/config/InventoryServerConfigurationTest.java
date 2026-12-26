package com.workshop.inventory.server.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.workshop.inventory.server.domain.IdempotencyTracker;
import com.workshop.inventory.server.domain.InventoryStore;
import com.workshop.inventory.server.domain.PersistentInventoryStore;
import com.workshop.inventory.server.grpc.InventoryMutationOutcomeMapper;
import com.workshop.inventory.server.grpc.InventoryProductMapper;
import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import com.workshop.inventory.server.registration.ShardIdentity;
import com.workshop.transport.retry.JitteredExponentialBackoff;
import com.workshop.transport.client.NettyGrpcChannelFactory;
import com.workshop.transport.security.GrpcTlsContexts;
import com.workshop.transport.telemetry.GrpcClientTelemetryInterceptor;
import com.workshop.transport.telemetry.GrpcTransportMetrics;
import com.workshop.transport.telemetry.TelemetryContextFactory;
import io.grpc.ManagedChannel;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InventoryServerConfigurationTest {

    @TempDir
    private Path temporaryDirectory;

    @Test
    void constructsDomainTransportAndObservabilityBeans() {
        final InventoryServerConfiguration configuration = new InventoryServerConfiguration();
        final Clock clock = configuration.inventoryClock();
        final IdempotencyTracker tracker = configuration.idempotencyTracker(clock, 10_000L);
        final InventoryStore store = configuration.inventoryStore(tracker, clock, false, "unused.properties");
        final ShardIdentity identity = configuration.shardIdentity(1, 3, "inventory.local", 9092, "inventory");
        final InventoryProductMapper productMapper = configuration.inventoryProductMapper(identity);
        final InventoryMutationOutcomeMapper outcomeMapper =
                configuration.inventoryMutationOutcomeMapper(productMapper);
        final InventoryRpcMetrics metrics = configuration.inventoryRpcMetrics(
                new SimpleMeterRegistry(), identity);
        final JitteredExponentialBackoff backoff = configuration.registryReconnectBackoff(1000, 30_000, 0.2, 8);
        final SimpleMeterRegistry transportRegistry = new SimpleMeterRegistry();
        final ManagedChannel registryChannel =
                configuration.registryChannel("localhost", 9090, new NettyGrpcChannelFactory(new GrpcTlsContexts()));
        final GrpcTlsContexts plaintextContexts =
                new InventoryServerGrpcTransportConfiguration().plaintextGrpcTlsContexts();
        assertNotNull(new InventoryServerGrpcTransportConfiguration().nettyGrpcChannelFactory(
                plaintextContexts,
                new GrpcClientTelemetryInterceptor(
                        new TelemetryContextFactory(), new GrpcTransportMetrics(transportRegistry, 100))));

        assertEquals("inventory-1", identity.instanceId());
        assertTrue(store.list("").isEmpty());
        assertTrue(store instanceof com.workshop.inventory.server.domain.InMemoryInventoryStore);
        assertNotNull(outcomeMapper);
        assertNotNull(metrics);
        assertTrue(plaintextContexts.serverSslContext().isEmpty());
        assertTrue(plaintextContexts.clientSslContext().isEmpty());
        final Duration retryDelay = backoff.nextDelay();
        assertTrue(retryDelay.compareTo(Duration.ofMillis(800)) >= 0);
        assertTrue(retryDelay.compareTo(Duration.ofMillis(1200)) <= 0);
        registryChannel.shutdownNow();
        transportRegistry.close();
    }

    @Test
    void enablesThePersistentStoreOnlyWhenConfigured() {
        final InventoryServerConfiguration configuration = new InventoryServerConfiguration();
        final Clock clock = configuration.inventoryClock();
        final IdempotencyTracker tracker = configuration.idempotencyTracker(clock, 10_000L);
        final InventoryStore store = configuration.inventoryStore(
                tracker, clock, true, temporaryDirectory.resolve("durable.properties").toString());

        assertTrue(store instanceof PersistentInventoryStore);
        assertTrue(store.list("").isEmpty());
    }

    @Test
    void rejectsInvalidRetentionAndShardConfiguration() {
        final InventoryServerConfiguration configuration = new InventoryServerConfiguration();
        final Clock clock = configuration.inventoryClock();
        assertThrows(IllegalArgumentException.class, () -> configuration.idempotencyTracker(clock, 0));
        assertThrows(IllegalArgumentException.class,
                () -> configuration.shardIdentity(3, 3, "localhost", 9091, "inventory"));
    }
}