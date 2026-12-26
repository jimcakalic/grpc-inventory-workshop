package com.workshop.inventory.client;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.workshop.transport.security.GrpcTlsContexts;
import com.workshop.transport.client.NettyGrpcChannelFactory;
import com.workshop.transport.telemetry.GrpcClientTelemetryInterceptor;
import com.workshop.transport.telemetry.GrpcTransportMetrics;
import com.workshop.transport.telemetry.TelemetryContextFactory;
import io.grpc.ManagedChannel;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import org.junit.jupiter.api.Test;

class InventoryClientConfigurationTest {

    @Test
    void createsManagedRegistryChannelAndVirtualScheduler() {
        final InventoryClientConfiguration configuration = new InventoryClientConfiguration();
        final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        final GrpcTransportMetrics transportMetrics = new GrpcTransportMetrics(meterRegistry, 100);
        final GrpcClientTelemetryInterceptor telemetryInterceptor =
                new GrpcClientTelemetryInterceptor(new TelemetryContextFactory(), transportMetrics);
        final NettyGrpcChannelFactory channelFactory =
                configuration.nettyGrpcChannelFactory(new GrpcTlsContexts(), telemetryInterceptor);
        final ManagedChannel channel = configuration.registryChannel(
                "localhost", 9090, channelFactory);
        final GrpcTlsContexts plaintextContexts = configuration.plaintextGrpcTlsContexts();
        final ScheduledExecutorService scheduler = configuration.inventoryClientScheduler();
        final InventoryClientSettings settings = configuration.inventoryClientSettings(
                "inventory", "inventory-", 3, 1000, 100, 5000, 10_000, 0.2, 4);
        final ReconnectBackoffFactory backoffFactory = configuration.inventoryClientReconnectBackoffFactory(settings);

        assertNotNull(channel);
        assertTrue(plaintextContexts.serverSslContext().isEmpty());
        assertTrue(plaintextContexts.clientSslContext().isEmpty());
        assertNotNull(scheduler);
        assertNotNull(settings);
        assertNotNull(configuration.inventoryClientClock());
        assertNotNull(transportMetrics);
        assertNotNull(backoffFactory.create());
        channel.shutdownNow();
        scheduler.shutdownNow();
        meterRegistry.close();
    }

    @Test
    void rejectsInvalidReconnectFactorySettings() {
        assertThrows(NullPointerException.class,
                () -> new ReconnectBackoffFactory(null, Duration.ofSeconds(1), 0.2, 1));
        assertThrows(NullPointerException.class,
                () -> new ReconnectBackoffFactory(Duration.ofMillis(1), null, 0.2, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new ReconnectBackoffFactory(Duration.ZERO, Duration.ofSeconds(1), 0.2, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new ReconnectBackoffFactory(Duration.ofNanos(-1), Duration.ofSeconds(1), 0.2, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new ReconnectBackoffFactory(Duration.ofSeconds(2), Duration.ofSeconds(1), 0.2, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new ReconnectBackoffFactory(Duration.ofMillis(1), Duration.ofSeconds(1), Double.NaN, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new ReconnectBackoffFactory(Duration.ofMillis(1), Duration.ofSeconds(1), -0.1, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new ReconnectBackoffFactory(Duration.ofMillis(1), Duration.ofSeconds(1), 1.1, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new ReconnectBackoffFactory(Duration.ofMillis(1), Duration.ofSeconds(1), 0.2, 0));
    }
}