package com.workshop.inventory.server.domain;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Thread-safe tracker preventing duplicate inventory mutations across gRPC retries and stream restarts.
 *
 * <p>Entries expire lazily after the configured time-to-live to keep shard memory bounded.
 */
public final class IdempotencyTracker {

    private final ConcurrentMap<String, RecordedEntry> entries = new ConcurrentHashMap<>();
    private final ReentrantLock[] keyLocks;
    private final Duration retentionWindow;
    private final Clock clock;

    /**
     * Creates a tracker with the specified retention window and clock.
     *
     * @param retentionWindow duration for which processed keys remain deduplicated
     * @param clock time source used for expiration checks
     */
    public IdempotencyTracker(final Duration retentionWindow, final Clock clock) {
        this.retentionWindow = Objects.requireNonNull(retentionWindow, "retentionWindow must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        if (retentionWindow.isNegative() || retentionWindow.isZero()) {
            throw new IllegalArgumentException("retentionWindow must be positive");
        }
        this.keyLocks = new ReentrantLock[64];
        for (int index = 0; index < keyLocks.length; index++) {
            keyLocks[index] = new ReentrantLock();
        }
    }

    /**
     * Returns the previously recorded snapshot if the key is still within its retention window.
     *
     * @param idempotencyKey non-blank deduplication key
     * @return optional prior snapshot
     */
    public Optional<InventorySnapshot> findPrior(final String idempotencyKey) {
        validateKey(idempotencyKey);
        final RecordedEntry entry = entries.get(idempotencyKey);
        Optional<InventorySnapshot> prior = Optional.empty();
        if (entry != null) {
            if (entry.isExpiredAt(clock.instant(), retentionWindow)) {
                entries.remove(idempotencyKey, entry);
            } else {
                prior = Optional.of(entry.snapshot());
            }
        }
        return prior;
    }

    /**
     * Records a completed mutation outcome under the given idempotency key.
     *
     * @param idempotencyKey non-blank deduplication key
     * @param snapshot resulting inventory snapshot
     */
    public void record(final String idempotencyKey, final InventorySnapshot snapshot) {
        validateKey(idempotencyKey);
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        entries.put(idempotencyKey, new RecordedEntry(snapshot, clock.instant()));
    }

    /**
     * Serializes a mutation by idempotency key and records only successful results.
     *
     * <p>Striped locks bound lock memory while ensuring concurrent retries of one key cannot
     * both mutate stock. Mutations with colliding stripes are serialized but remain correct.</p>
     *
     * @param idempotencyKey non-blank deduplication key
     * @param mutation operation to run when no unexpired prior result exists
     * @return successful mutation, duplicate replay, or rejected outcome
     */
    public InventoryMutationOutcome executeOnce(
            final String idempotencyKey,
            final Supplier<InventoryMutationOutcome> mutation) {
        validateKey(idempotencyKey);
        Objects.requireNonNull(mutation, "mutation must not be null");
        final ReentrantLock keyLock = keyLocks[Math.floorMod(idempotencyKey.hashCode(), keyLocks.length)];
        keyLock.lock();
        try {
            final Optional<InventorySnapshot> prior = findPrior(idempotencyKey);
            final InventoryMutationOutcome outcome;
            if (prior.isPresent()) {
                outcome = new InventoryMutationOutcome.Duplicate(prior.orElseThrow());
            } else {
                outcome = mutation.get();
                if (outcome instanceof InventoryMutationOutcome.Applied applied) {
                    record(idempotencyKey, applied.snapshot());
                }
            }
            return outcome;
        } finally {
            keyLock.unlock();
        }
    }

    private static void validateKey(final String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey must not be blank");
        }
    }

    private record RecordedEntry(InventorySnapshot snapshot, Instant recordedAt) {
        private boolean isExpiredAt(final Instant now, final Duration window) {
            return recordedAt.plus(window).isBefore(now);
        }
    }
}
