package com.workshop.inventory.client;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.grpc.ManagedChannel;
import java.util.concurrent.ScheduledExecutorService;
import org.junit.jupiter.api.Test;

class InventoryClientConfigurationTest {

    @Test
    void createsManagedRegistryChannelAndVirtualScheduler() {
        final InventoryClientConfiguration configuration = new InventoryClientConfiguration();
        final ManagedChannel channel = configuration.registryChannel("localhost", 9090);
        final ScheduledExecutorService scheduler = configuration.inventoryClientScheduler();
        final InventoryClientSettings settings = configuration.inventoryClientSettings("inventory", "inventory-", 3, 1000);

        assertNotNull(channel);
        assertNotNull(scheduler);
        assertNotNull(settings);
        channel.shutdownNow();
        scheduler.shutdownNow();
    }
}