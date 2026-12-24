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
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientSettings("inventory", "inventory-", 3, 10, 0, 10, 30, 0.2, 8));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientSettings("inventory", "inventory-", 3, 10, 1, 0, 30, 0.2, 8));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientSettings("inventory", "inventory-", 3, 10, 1, 10, 9, 0.2, 8));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientSettings("inventory", "inventory-", 3, 10, 1, 10, 30, Double.NaN, 8));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientSettings("inventory", "inventory-", 3, 10, 1, 10, 30, -0.1, 8));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientSettings("inventory", "inventory-", 3, 10, 1, 10, 30, 1.1, 8));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientSettings("inventory", "inventory-", 3, 10, 1, 10, 30, 0.2, 0));
    }
}