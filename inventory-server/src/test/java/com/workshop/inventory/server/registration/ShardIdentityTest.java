package com.workshop.inventory.server.registration;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ShardIdentityTest {

    @Test
    void validatesRegistryAndShardCoordinates() {
        assertThrows(IllegalArgumentException.class,
                () -> new ShardIdentity(null, "inventory", 0, 3, "localhost", 9091));
        assertThrows(IllegalArgumentException.class,
                () -> new ShardIdentity(" ", "inventory", 0, 3, "localhost", 9091));
        assertThrows(IllegalArgumentException.class,
                () -> new ShardIdentity("inventory-0", null, 0, 3, "localhost", 9091));
        assertThrows(IllegalArgumentException.class,
                () -> new ShardIdentity("inventory-0", " ", 0, 3, "localhost", 9091));
        assertThrows(IllegalArgumentException.class,
                () -> new ShardIdentity("inventory-0", "inventory", -1, 3, "localhost", 9091));
        assertThrows(IllegalArgumentException.class,
                () -> new ShardIdentity("inventory-0", "inventory", 0, 0, "localhost", 9091));
        assertThrows(IllegalArgumentException.class,
                () -> new ShardIdentity("inventory-3", "inventory", 3, 3, "localhost", 9091));
        assertThrows(IllegalArgumentException.class,
                () -> new ShardIdentity("inventory-0", "inventory", 0, 3, " ", 9091));
        assertThrows(IllegalArgumentException.class,
                () -> new ShardIdentity("inventory-0", "inventory", 0, 3, null, 9091));
        assertThrows(IllegalArgumentException.class,
                () -> new ShardIdentity("inventory-0", "inventory", 0, 3, "localhost", 0));
        assertThrows(IllegalArgumentException.class,
                () -> new ShardIdentity("inventory-0", "inventory", 0, 3, "localhost", 65_536));
    }
}