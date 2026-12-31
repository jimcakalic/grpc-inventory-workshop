package com.workshop.inventory.server.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Verifies atomic stock replenishment, reservation, idempotency replay, and invariant checks.
 */
class InMemoryInventoryStoreTest {

    private Clock fixedClock;
    private InMemoryInventoryStore store;

    @BeforeEach
    void setUp() {
        fixedClock = Clock.fixed(Instant.parse("2026-12-21T12:00:00Z"), ZoneOffset.UTC);
        store = new InMemoryInventoryStore(new IdempotencyTracker(Duration.ofMinutes(5), fixedClock), fixedClock);
    }

    @Test
    void replenishesAndReservesAtomically() {
        final InventorySnapshot seeded = store.replenish("SKU-100", 10);
        assertEquals(10, seeded.availableQuantity());
        assertEquals(1L, seeded.version());
        assertEquals(12, store.replenish("SKU-100", 2).availableQuantity());

        final ReservationOutcome outcome = store.reserve("SKU-100", 4, "key-1");
        final ReservationOutcome.Reserved reserved = assertInstanceOf(ReservationOutcome.Reserved.class, outcome);
        assertEquals(8, reserved.snapshot().availableQuantity());
        assertEquals(4, reserved.snapshot().reservedQuantity());
        assertEquals(3L, reserved.snapshot().version());
    }

    @Test
    void replaysDuplicateReservationWithoutDoubleDeduction() {
        store.replenish("SKU-200", 5);
        store.reserve("SKU-200", 3, "dup-key");

        final ReservationOutcome replay = store.reserve("SKU-200", 3, "dup-key");
        final ReservationOutcome.DuplicateIgnored ignored =
                assertInstanceOf(ReservationOutcome.DuplicateIgnored.class, replay);
        assertEquals(2, ignored.priorOutcome().availableQuantity());
        assertEquals(Optional.of(2), store.inspect("SKU-200").map(InventorySnapshot::availableQuantity));
    }

    @Test
    void rejectsReservationWhenStockIsInsufficient() {
        store.replenish("SKU-300", 2);
        final ReservationOutcome outcome = store.reserve("SKU-300", 5, "over-key");
        final ReservationOutcome.InsufficientStock insufficient =
                assertInstanceOf(ReservationOutcome.InsufficientStock.class, outcome);
        assertEquals(2, insufficient.available());
        assertEquals(5, insufficient.requested());
    }

    @Test
    void validatesInvariantsOnInvalidArguments() {
        assertThrows(IllegalArgumentException.class, () -> store.replenish(" ", 1));
        assertThrows(IllegalArgumentException.class, () -> store.replenish("SKU-1", 0));
        assertThrows(IllegalArgumentException.class, () -> store.reserve("SKU-1", 0, "k"));
        assertThrows(IllegalArgumentException.class, () -> store.createProduct("k", "SKU-1", " ", 1));
        assertThrows(IllegalArgumentException.class, () -> store.createProduct("k", "SKU-1", "Name", -1));
        assertThrows(IllegalArgumentException.class, () -> store.allocate("SKU-1", 1, "k", -1));
        assertThrows(IllegalArgumentException.class, () -> store.release("SKU-1", 0, "k", 0));
        assertThrows(NullPointerException.class, () -> store.reserve(null, 1, "k", 0));
        assertThrows(NullPointerException.class, () -> store.reserve("SKU-1", 1, null, 0));
        assertThrows(IllegalArgumentException.class, () -> store.reserve(" ", 1, "k", 0));
        assertThrows(IllegalArgumentException.class, () -> store.reserve("SKU-1", 1, " ", 0));
        assertThrows(NullPointerException.class, () -> store.list(null));
        assertTrue(store.inspect("MISSING").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> store.inspect(" "));
    }

    @Test
    void createsProductsAndReplaysSuccessfulCommands() {
        final InventoryMutationOutcome createdOutcome = store.createProduct("create-1", "SKU-400", "Widget", 8);
        final InventorySnapshot created = assertInstanceOf(InventoryMutationOutcome.Applied.class, createdOutcome).snapshot();
        assertEquals("Widget", created.name());
        assertEquals(8, created.availableQuantity());
        assertEquals(0, created.reservedQuantity());
        assertEquals(0, created.allocatedQuantity());

        final InventoryMutationOutcome duplicate = store.createProduct("create-1", "SKU-400", "Widget", 8);
        assertEquals(created, assertInstanceOf(InventoryMutationOutcome.Duplicate.class, duplicate).snapshot());
        assertInstanceOf(
                InventoryMutationOutcome.ProductAlreadyExists.class,
                store.createProduct("create-2", "SKU-400", "Other", 1));

        final InventoryMutationOutcome replenished = store.replenish("add-1", "SKU-400", 2);
        assertEquals(10, assertInstanceOf(InventoryMutationOutcome.Applied.class, replenished)
                .snapshot().availableQuantity());
        final InventoryMutationOutcome duplicateReplenishment = store.replenish("add-1", "SKU-400", 2);
        assertEquals(10, assertInstanceOf(InventoryMutationOutcome.Duplicate.class, duplicateReplenishment)
                .snapshot().availableQuantity());
    }

    @Test
    void reservesAllocatesReleasesAndChecksVersions() {
        store.createProduct("create", "SKU-500", "Gadget", 10);

        final InventoryMutationOutcome reservedOutcome = store.reserve("SKU-500", 4, "reserve", 1L);
        final InventorySnapshot reserved = assertInstanceOf(InventoryMutationOutcome.Applied.class, reservedOutcome)
                .snapshot();
        assertEquals(6, reserved.availableQuantity());
        assertEquals(4, reserved.reservedQuantity());
        assertEquals(2L, reserved.version());

        final InventorySnapshot allocated = assertInstanceOf(
                        InventoryMutationOutcome.Applied.class,
                        store.allocate("SKU-500", 2, "allocate", 2L))
                .snapshot();
        assertEquals(4, allocated.availableQuantity());
        assertEquals(2, allocated.allocatedQuantity());

        final InventorySnapshot released = assertInstanceOf(
                        InventoryMutationOutcome.Applied.class,
                        store.release("SKU-500", 3, "release", 3L))
                .snapshot();
        assertEquals(7, released.availableQuantity());
        assertEquals(1, released.reservedQuantity());
        assertEquals(4L, released.version());

        assertInstanceOf(
                InventoryMutationOutcome.VersionConflict.class,
                store.reserve("SKU-500", 1, "stale", 3L));
        assertInstanceOf(
                InventoryMutationOutcome.InsufficientStock.class,
                store.allocate("SKU-500", 20, "too-many", 0L));
        assertInstanceOf(
                InventoryMutationOutcome.InsufficientReservation.class,
                store.release("SKU-500", 2, "too-much-release", 0L));
    }

    @Test
    void leavesSnapshotUnchangedWhenReservationUsesStaleVersion() {
        store.createProduct("create", "SKU-501", "Gadget", 10);
        assertInstanceOf(InventoryMutationOutcome.Applied.class, store.reserve("SKU-501", 4, "first", 1L));

        final InventorySnapshot before = store.inspect("SKU-501").orElseThrow();
        assertEquals(6, before.availableQuantity());
        assertEquals(4, before.reservedQuantity());
        assertEquals(0, before.allocatedQuantity());
        assertEquals(2L, before.version());

        final InventoryMutationOutcome outcome = store.reserve("SKU-501", 2, "stale", 1L);
        assertEquals(new InventoryMutationOutcome.VersionConflict("SKU-501", 1L, 2L), outcome);
        assertEquals(Optional.of(before), store.inspect("SKU-501"));
    }

    @Test
    void reportsMissingProductsAndListsByPrefix() {
        assertInstanceOf(InventoryMutationOutcome.ProductNotFound.class, store.reserve("MISSING", 1, "missing", 0L));
        assertInstanceOf(InventoryMutationOutcome.ProductNotFound.class, store.allocate("MISSING", 1, "missing-a", 0L));
        assertInstanceOf(InventoryMutationOutcome.ProductNotFound.class, store.release("MISSING", 1, "missing-r", 0L));
        store.createProduct("c-2", "SKU-602", "Two", 1);
        store.createProduct("c-1", "SKU-601", "One", 1);
        store.createProduct("c-3", "OTHER", "Other", 1);

        assertEquals(List.of("SKU-601", "SKU-602"), store.list("SKU-").stream()
                .map(InventorySnapshot::sku)
                .toList());
        assertEquals(3, store.list("").size());
        assertInstanceOf(ReservationOutcome.InsufficientStock.class, store.reserve("MISSING", 2, "legacy-missing"));
    }
}
