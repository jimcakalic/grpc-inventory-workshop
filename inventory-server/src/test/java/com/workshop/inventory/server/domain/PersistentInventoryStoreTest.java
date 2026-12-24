package com.workshop.inventory.server.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies durable inventory restart, version retention, idempotency, and fail-closed writes. */
class PersistentInventoryStoreTest {

    @TempDir
    private Path temporaryDirectory;

    @Test
    void restoresBalancesVersionsAndRetryKeysWithoutDeductingTwice() {
        final Clock clock = Clock.fixed(Instant.parse("2026-12-23T12:00:00Z"), ZoneOffset.UTC);
        final PersistentInventoryStore first = store(clock, "restart.properties");
        first.createProduct("create-once", "SKU-1", "Widget", 12);
        final InventoryMutationOutcome.Applied reserved = assertInstanceOf(
                InventoryMutationOutcome.Applied.class, first.reserve("SKU-1", 4, "reserve-once", 1L));
        first.flush();

        final PersistentInventoryStore restarted = store(clock, "restart.properties");
        assertEquals(Optional.of(reserved.snapshot()), restarted.inspect("SKU-1"));
        assertEquals(reserved.snapshot(), assertInstanceOf(
                InventoryMutationOutcome.Duplicate.class,
                restarted.reserve("SKU-1", 4, "reserve-once", 1L)).snapshot());
        assertEquals(8, restarted.inspect("SKU-1").orElseThrow().availableQuantity());
        assertEquals(4, restarted.inspect("SKU-1").orElseThrow().reservedQuantity());
        assertEquals(2L, restarted.inspect("SKU-1").orElseThrow().version());
    }

    @Test
    void expiresPersistedRetryKeysFromTheirOriginalTimestamp() {
        final Instant committedAt = Instant.parse("2026-12-23T12:00:00Z");
        final Clock beforeExpiry = Clock.fixed(committedAt, ZoneOffset.UTC);
        final PersistentInventoryStore first = store(beforeExpiry, "expiry.properties");
        first.replenish("SKU-2", 3);
        first.replenish("add-once", "SKU-2", 2);

        final Clock afterExpiry = Clock.offset(beforeExpiry, Duration.ofMinutes(6));
        final PersistentInventoryStore restarted = store(afterExpiry, "expiry.properties");
        final InventoryMutationOutcome.Applied applied = assertInstanceOf(
                InventoryMutationOutcome.Applied.class, restarted.replenish("add-once", "SKU-2", 2));

        assertEquals(7, applied.snapshot().availableQuantity());
        assertEquals(3L, applied.snapshot().version());
    }

    @Test
    void commitsEveryMutationFormAndPreservesLegacyReservationOutcomes() {
        final Clock clock = Clock.fixed(Instant.parse("2026-12-23T12:00:00Z"), ZoneOffset.UTC);
        final PersistentInventoryStore store = store(clock, "operations.properties");
        store.createProduct("create", "SKU-3", "Gadget", 10);
        assertInstanceOf(InventoryMutationOutcome.Duplicate.class,
                store.createProduct("create", "SKU-3", "Gadget", 10));
        assertInstanceOf(InventoryMutationOutcome.ProductAlreadyExists.class,
                store.createProduct("create-other", "SKU-3", "Other", 1));
        store.replenish("SKU-3", 1);
        store.replenish("replenish", "SKU-3", 1);
        assertInstanceOf(InventoryMutationOutcome.Duplicate.class,
                store.replenish("replenish", "SKU-3", 1));
        assertInstanceOf(ReservationOutcome.Reserved.class, store.reserve("SKU-3", 2, "legacy-reserve"));
        assertInstanceOf(ReservationOutcome.DuplicateIgnored.class, store.reserve("SKU-3", 2, "legacy-reserve"));
        store.reserve("SKU-3", 1, "reserve", 0L);
        store.allocate("SKU-3", 1, "allocate", 0L);
        store.release("SKU-3", 1, "release", 0L);
        assertEquals(1, store.list("SKU-").size());
        assertEquals(1, store.list("").size());
        assertEquals("SKU-3", store.inspect("SKU-3").orElseThrow().sku());
        assertEquals(Optional.empty(), store.inspect("MISSING"));
    }

    @Test
    void disablesFurtherMutationsAfterACommitFailure() throws IOException {
        final Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        final Path journalPath = temporaryDirectory.resolve("blocked.properties");
        final PersistentInventoryStore store = store(clock, "blocked.properties");
        Files.createDirectory(journalPath);

        assertThrows(IllegalStateException.class, () -> store.createProduct("key", "SKU-4", "Blocked", 2));
        assertThrows(IllegalStateException.class, () -> store.replenish("SKU-4", 1));
        assertThrows(IllegalStateException.class, store::flush);
    }

    private PersistentInventoryStore store(final Clock clock, final String fileName) {
        final IdempotencyTracker tracker = new IdempotencyTracker(Duration.ofMinutes(5), clock);
        final InMemoryInventoryStore delegate = new InMemoryInventoryStore(tracker, clock);
        return new PersistentInventoryStore(
                delegate, new InventorySnapshotJournal(temporaryDirectory.resolve(fileName)));
    }
}