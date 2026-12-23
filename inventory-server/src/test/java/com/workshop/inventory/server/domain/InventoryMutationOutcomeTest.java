package com.workshop.inventory.server.domain;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class InventoryMutationOutcomeTest {

    @Test
    void validatesMutationOutcomeMementos() {
        final InventorySnapshot snapshot = new InventorySnapshot("SKU-900", "Widget", 1, 0, 0, 1L, Instant.EPOCH);
        assertThrows(NullPointerException.class, () -> new InventoryMutationOutcome.Applied(null));
        assertThrows(NullPointerException.class, () -> new InventoryMutationOutcome.Duplicate(null));
        assertThrows(IllegalArgumentException.class, () -> new InventoryMutationOutcome.InsufficientStock(" ", 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new InventoryMutationOutcome.InsufficientStock("SKU", -1, 1));
        assertThrows(IllegalArgumentException.class, () -> new InventoryMutationOutcome.InsufficientStock("SKU", 0, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new InventoryMutationOutcome.InsufficientReservation("SKU", -1, 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> new InventoryMutationOutcome.InsufficientReservation("SKU", 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new InventoryMutationOutcome.VersionConflict("SKU", 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new InventoryMutationOutcome.VersionConflict("SKU", 1, -1));
        assertThrows(IllegalArgumentException.class, () -> new InventoryMutationOutcome.ProductAlreadyExists(" "));
        assertThrows(IllegalArgumentException.class, () -> new InventoryMutationOutcome.ProductNotFound(null));
        new InventoryMutationOutcome.Applied(snapshot);
        new InventoryMutationOutcome.Duplicate(snapshot);
        new InventoryMutationOutcome.InsufficientStock("SKU", 0, 1);
        new InventoryMutationOutcome.InsufficientReservation("SKU", 0, 1);
        new InventoryMutationOutcome.VersionConflict("SKU", 1, 1);
        new InventoryMutationOutcome.ProductAlreadyExists("SKU");
        new InventoryMutationOutcome.ProductNotFound("SKU");
    }
}