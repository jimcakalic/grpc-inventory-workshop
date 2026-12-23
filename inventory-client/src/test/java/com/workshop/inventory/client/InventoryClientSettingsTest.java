package com.workshop.inventory.client;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class InventoryClientSettingsTest {

    @Test
    void validatesDiscoveryAndShardSettings() {
        new InventoryClientSettings("inventory", "inventory-", 3, 1000L);
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientSettings(null, "inventory-", 3, 1000L));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientSettings(" ", "inventory-", 3, 1000L));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientSettings("inventory", null, 3, 1000L));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientSettings("inventory", " ", 3, 1000L));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientSettings("inventory", "inventory-", 0, 1000L));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientSettings("inventory", "inventory-", 3, 0L));
    }
}