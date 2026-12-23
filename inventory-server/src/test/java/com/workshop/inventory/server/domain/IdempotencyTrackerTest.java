package com.workshop.inventory.server.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class IdempotencyTrackerTest {

    @Test
    void recordsReplaysExpiresAndAllowsACommandAgain() {
        final MutableClock clock = new MutableClock(Instant.parse("2026-12-22T12:00:00Z"));
        final IdempotencyTracker tracker = new IdempotencyTracker(Duration.ofMinutes(5), clock);
        final InventorySnapshot snapshot = new InventorySnapshot("SKU-700", "Seven", 4, 0, 0, 1L, clock.instant());
        assertTrue(tracker.findPrior("unknown").isEmpty());

        final InventoryMutationOutcome first = tracker.executeOnce(
                "once",
                () -> new InventoryMutationOutcome.Applied(snapshot));
        assertEquals(snapshot, assertInstanceOf(InventoryMutationOutcome.Applied.class, first).snapshot());
        final InventoryMutationOutcome replay = tracker.executeOnce(
                "once",
                () -> new InventoryMutationOutcome.Applied(snapshot));
        assertEquals(snapshot, assertInstanceOf(InventoryMutationOutcome.Duplicate.class, replay).snapshot());

        clock.advance(Duration.ofMinutes(6));
        assertTrue(tracker.findPrior("once").isEmpty());
        assertInstanceOf(
                InventoryMutationOutcome.Applied.class,
                tracker.executeOnce("once", () -> new InventoryMutationOutcome.Applied(snapshot)));
    }

    @Test
    void validatesTrackerDependenciesAndKeys() {
        final Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        assertThrows(NullPointerException.class, () -> new IdempotencyTracker(null, clock));
        assertThrows(NullPointerException.class, () -> new IdempotencyTracker(Duration.ofMinutes(1), null));
        assertThrows(IllegalArgumentException.class, () -> new IdempotencyTracker(Duration.ZERO, clock));
        assertThrows(IllegalArgumentException.class, () -> new IdempotencyTracker(Duration.ofSeconds(-1), clock));

        final IdempotencyTracker tracker = new IdempotencyTracker(Duration.ofMinutes(1), clock);
        assertThrows(IllegalArgumentException.class, () -> tracker.findPrior(null));
        assertThrows(IllegalArgumentException.class, () -> tracker.findPrior(" "));
        assertThrows(IllegalArgumentException.class, () -> tracker.record(null,
                new InventorySnapshot("SKU", "Product", 0, 0, 0, 0, Instant.EPOCH)));
        assertThrows(IllegalArgumentException.class, () -> tracker.record(" ",
                new InventorySnapshot("SKU", "Product", 0, 0, 0, 0, Instant.EPOCH)));
        assertThrows(NullPointerException.class, () -> tracker.record("key", null));
        assertThrows(NullPointerException.class, () -> tracker.executeOnce("key", null));
    }

    private static final class MutableClock extends Clock {

        private final AtomicReference<Instant> currentInstant;

        private MutableClock(final Instant initialInstant) {
            this.currentInstant = new AtomicReference<>(initialInstant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return new MutableClock(currentInstant.get());
        }

        @Override
        public Instant instant() {
            return currentInstant.get();
        }

        private void advance(final Duration duration) {
            currentInstant.updateAndGet(instant -> instant.plus(duration));
        }
    }
}