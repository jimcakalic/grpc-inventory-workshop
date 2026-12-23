package com.workshop.inventory.server.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class ReservationOutcomeTest {

    @Test
    void validatesLegacyReservationMementos() {
        final InventorySnapshot snapshot = new InventorySnapshot("SKU-RES", "Reserve", 3, 0, 0, 1L, Instant.EPOCH);
        new ReservationOutcome.Reserved(snapshot);
        new ReservationOutcome.InsufficientStock("SKU-RES", 0, 1);
        new ReservationOutcome.DuplicateIgnored("retry", snapshot);

        assertThrows(NullPointerException.class, () -> new ReservationOutcome.Reserved(null));
        assertThrows(IllegalArgumentException.class,
                () -> new ReservationOutcome.InsufficientStock(null, 0, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new ReservationOutcome.InsufficientStock(" ", 0, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new ReservationOutcome.InsufficientStock("SKU", -1, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new ReservationOutcome.InsufficientStock("SKU", 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new ReservationOutcome.DuplicateIgnored(null, snapshot));
        assertThrows(IllegalArgumentException.class,
                () -> new ReservationOutcome.DuplicateIgnored(" ", snapshot));
        assertThrows(NullPointerException.class,
                () -> new ReservationOutcome.DuplicateIgnored("retry", null));
    }

    @Test
    void adaptsSupportedMutationResultsForTheLegacyReservationContract() {
        final InventorySnapshot snapshot = new InventorySnapshot("SKU-RES", "Reserve", 3, 0, 0, 1L, Instant.EPOCH);
        assertInstanceOf(ReservationOutcome.Reserved.class,
                ReservationOutcome.fromMutation(new InventoryMutationOutcome.Applied(snapshot), "retry", "SKU-RES", 1));
        assertInstanceOf(ReservationOutcome.DuplicateIgnored.class,
                ReservationOutcome.fromMutation(new InventoryMutationOutcome.Duplicate(snapshot), "retry", "SKU-RES", 1));
        final ReservationOutcome.InsufficientStock shortage = assertInstanceOf(
                ReservationOutcome.InsufficientStock.class,
                ReservationOutcome.fromMutation(
                        new InventoryMutationOutcome.InsufficientStock("SKU-RES", 0, 1), "retry", "SKU-RES", 1));
        assertEquals(0, shortage.available());
        assertInstanceOf(ReservationOutcome.InsufficientStock.class,
                ReservationOutcome.fromMutation(
                        new InventoryMutationOutcome.ProductNotFound("SKU-RES"), "retry", "SKU-RES", 1));
        assertThrows(NullPointerException.class,
                () -> ReservationOutcome.fromMutation(null, "retry", "SKU-RES", 1));
        assertThrows(IllegalStateException.class,
                () -> ReservationOutcome.fromMutation(
                        new InventoryMutationOutcome.VersionConflict("SKU-RES", 2, 1), "retry", "SKU-RES", 1));
    }
}