package com.workshop.inventory.server.domain;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies atomic inventory snapshot journal validation and recovery behavior. */
class InventorySnapshotJournalTest {

    @TempDir
    private Path temporaryDirectory;

    @Test
    void loadsMissingFileAndRoundTripsProductsAndRetryRecords() {
        final InventorySnapshotJournal journal = new InventorySnapshotJournal(temporaryDirectory.resolve("state.properties"));
        assertTrue(journal.load().isEmpty());

        final InventoryStoreState emptyState = new InventoryStoreState(List.of(), List.of());
        journal.write(emptyState);
        assertEquals(emptyState, journal.load().orElseThrow());

        final InventorySnapshotJournal shortNameJournal = new InventorySnapshotJournal(temporaryDirectory.resolve("x"));
        shortNameJournal.write(emptyState);
        assertEquals(emptyState, shortNameJournal.load().orElseThrow());

        final Instant timestamp = Instant.parse("2026-12-23T12:00:00Z");
        final InventorySnapshot product = new InventorySnapshot("SKU-1", "Widget", 7, 2, 1, 4, timestamp);
        final InventoryStoreState state = new InventoryStoreState(
                List.of(product), List.of(new IdempotencyTracker.RecordedMutation("command-key", product, timestamp)));
        journal.write(state);

        assertEquals(state, journal.load().orElseThrow());
    }

    @Test
    void rejectsUnsupportedAndIncompleteSnapshots() throws IOException {
        final Path file = temporaryDirectory.resolve("corrupt.properties");
        final InventorySnapshotJournal journal = new InventorySnapshotJournal(file);
        Files.writeString(file, "format=99\nproducts.count=0\nidempotency.count=0\n");
        assertThrows(IllegalStateException.class, journal::load);

        Files.writeString(file, "format=1\nproducts.count=-1\nidempotency.count=0\n");
        assertThrows(IllegalStateException.class, journal::load);

        Files.writeString(file, "format=1\nproducts.count=1\nidempotency.count=0\n");
        assertThrows(IllegalStateException.class, journal::load);
    }

    @Test
    void removesTemporarySnapshotAfterFailedAtomicReplacement() throws IOException {
        final Path target = temporaryDirectory.resolve("target-directory");
        Files.createDirectory(target);
        final InventorySnapshotJournal journal = new InventorySnapshotJournal(target);

        assertThrows(IllegalStateException.class, () -> journal.write(new InventoryStoreState(List.of(), List.of())));
        try (var files = Files.list(temporaryDirectory)) {
            assertEquals(List.of(target), files.toList());
        }
    }

    @Test
    void validatesStateMementosAndJournalPath() {
        assertThrows(NullPointerException.class, () -> new InventorySnapshotJournal(null));
        assertThrows(IllegalArgumentException.class, () -> new InventorySnapshotJournal(Path.of("")));
        final Path filesystemRoot = Path.of("").toAbsolutePath().getRoot();
        assertThrows(IllegalArgumentException.class, () -> new InventorySnapshotJournal(filesystemRoot));
        assertDoesNotThrow(() -> new InventorySnapshotJournal(Path.of("relative-state.properties")));
        assertThrows(NullPointerException.class, () -> new InventoryStoreState(null, List.of()));
        assertThrows(NullPointerException.class, () -> new InventoryStoreState(List.of(), null));
        assertThrows(NullPointerException.class, () -> new InventoryStoreState(List.of((InventorySnapshot) null), List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new IdempotencyTracker.RecordedMutation(" ",
                        new InventorySnapshot("SKU-2", "Two", 1, 0, 0, 1, Instant.EPOCH), Instant.EPOCH));
    }
}