package com.workshop.inventory.server.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class InventorySnapshotTest {

    @Test
    void preservesNamedAndLegacyProductSnapshots() {
        final Instant timestamp = Instant.parse("2026-12-22T12:00:00Z");
        final InventorySnapshot named = new InventorySnapshot("SKU-800", "Widget", 4, 2, 1, 7L, timestamp);
        final InventorySnapshot legacy = new InventorySnapshot("SKU-801", 5, 2L, timestamp);

        assertEquals("Widget", named.name());
        assertEquals(2, named.reservedQuantity());
        assertEquals("SKU-801", legacy.name());
        assertEquals(0, legacy.allocatedQuantity());
    }

    @Test
    void rejectsInvalidSnapshotInvariants() {
        final Instant timestamp = Instant.EPOCH;
        assertThrows(IllegalArgumentException.class,
                () -> new InventorySnapshot(null, "Name", 0, 0, 0, 0, timestamp));
        assertThrows(IllegalArgumentException.class, () -> new InventorySnapshot(" ", "Name", 0, 0, 0, 0, timestamp));
        assertThrows(IllegalArgumentException.class,
                () -> new InventorySnapshot("SKU", null, 0, 0, 0, 0, timestamp));
        assertThrows(IllegalArgumentException.class, () -> new InventorySnapshot("SKU", " ", 0, 0, 0, 0, timestamp));
        assertThrows(IllegalArgumentException.class, () -> new InventorySnapshot("SKU", "Name", -1, 0, 0, 0, timestamp));
        assertThrows(IllegalArgumentException.class, () -> new InventorySnapshot("SKU", "Name", 0, -1, 0, 0, timestamp));
        assertThrows(IllegalArgumentException.class, () -> new InventorySnapshot("SKU", "Name", 0, 0, -1, 0, timestamp));
        assertThrows(IllegalArgumentException.class, () -> new InventorySnapshot("SKU", "Name", 0, 0, 0, -1, timestamp));
        assertThrows(NullPointerException.class, () -> new InventorySnapshot("SKU", "Name", 0, 0, 0, 0, null));
    }
}