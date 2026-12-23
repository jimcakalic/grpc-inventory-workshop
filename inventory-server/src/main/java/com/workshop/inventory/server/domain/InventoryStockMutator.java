package com.workshop.inventory.server.domain;

import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Base64;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Owns atomic reserve, release, and allocation transitions for the shared product ledger.
 *
 * <p>Each SKU transition is linearized by {@link ConcurrentMap#compute}; retry keys are serialized
 * by the shared {@link IdempotencyTracker}.</p>
 */
public final class InventoryStockMutator {

    private final ConcurrentMap<String, InventorySnapshot> ledger;
    private final IdempotencyTracker tracker;
    private final Clock clock;

    /**
     * Creates a stock mutator over the inventory shard's shared state.
     *
     * @param ledger concurrent shard-local product map
     * @param tracker mutation retry tracker
     * @param clock timestamp source
     */
    public InventoryStockMutator(
            final ConcurrentMap<String, InventorySnapshot> ledger,
            final IdempotencyTracker tracker,
            final Clock clock) {
        this.ledger = Objects.requireNonNull(ledger, "ledger must not be null");
        this.tracker = Objects.requireNonNull(tracker, "tracker must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Reserves available units while applying optional optimistic concurrency validation.
     *
     * @param sku product identifier
     * @param quantity positive unit count
     * @param idempotencyKey caller retry key
     * @param expectedVersion expected version or zero when absent
     * @return operation outcome
     */
    public InventoryMutationOutcome reserve(
            final String sku,
            final int quantity,
            final String idempotencyKey,
            final long expectedVersion) {
        return moveStock(sku, quantity, idempotencyKey, expectedVersion, Movement.RESERVE);
    }

    /**
     * Releases reserved units back to availability.
     *
     * @param sku product identifier
     * @param quantity positive unit count
     * @param idempotencyKey caller retry key
     * @param expectedVersion expected version or zero when absent
     * @return operation outcome
     */
    public InventoryMutationOutcome release(
            final String sku,
            final int quantity,
            final String idempotencyKey,
            final long expectedVersion) {
        return moveStock(sku, quantity, idempotencyKey, expectedVersion, Movement.RELEASE);
    }

    /**
     * Moves available units into the allocated balance.
     *
     * @param sku product identifier
     * @param quantity positive unit count
     * @param idempotencyKey caller retry key
     * @param expectedVersion expected version or zero when absent
     * @return operation outcome
     */
    public InventoryMutationOutcome allocate(
            final String sku,
            final int quantity,
            final String idempotencyKey,
            final long expectedVersion) {
        return moveStock(sku, quantity, idempotencyKey, expectedVersion, Movement.ALLOCATE);
    }

    private InventoryMutationOutcome moveStock(
            final String sku,
            final int quantity,
            final String idempotencyKey,
            final long expectedVersion,
            final Movement movement) {
        validateCommand(sku, quantity, idempotencyKey, expectedVersion);
        final String commandKey = String.join(
                ".",
                movement.name(),
                Base64.getUrlEncoder().withoutPadding().encodeToString(sku.getBytes(StandardCharsets.UTF_8)),
                Integer.toString(quantity),
                Long.toString(expectedVersion),
                Base64.getUrlEncoder().withoutPadding().encodeToString(idempotencyKey.getBytes(StandardCharsets.UTF_8)));
        return tracker.executeOnce(commandKey, () -> {
            final AtomicReference<InventoryMutationOutcome> outcome = new AtomicReference<>();
            ledger.compute(sku, (key, existing) -> applyMovement(
                    key, existing, quantity, expectedVersion, movement, outcome));
            return outcome.get();
        });
    }

    private static void validateCommand(
            final String sku,
            final int quantity,
            final String idempotencyKey,
            final long expectedVersion) {
        Objects.requireNonNull(sku, "sku must not be null");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
        if (sku.isBlank()) {
            throw new IllegalArgumentException("sku must not be blank");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        if (expectedVersion < 0) {
            throw new IllegalArgumentException("expectedVersion must not be negative");
        }
        if (idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey must not be blank");
        }
    }

    private InventorySnapshot applyMovement(
            final String sku,
            final InventorySnapshot existing,
            final int quantity,
            final long expectedVersion,
            final Movement movement,
            final AtomicReference<InventoryMutationOutcome> outcome) {
        final InventorySnapshot updated;
        if (existing == null) {
            outcome.set(new InventoryMutationOutcome.ProductNotFound(sku));
            updated = null;
        } else if (expectedVersion > 0 && existing.version() != expectedVersion) {
            outcome.set(new InventoryMutationOutcome.VersionConflict(sku, expectedVersion, existing.version()));
            updated = existing;
        } else {
            updated = moveExistingStock(sku, existing, quantity, movement, outcome);
        }
        return updated;
    }

    private InventorySnapshot moveExistingStock(
            final String sku,
            final InventorySnapshot existing,
            final int quantity,
            final Movement movement,
            final AtomicReference<InventoryMutationOutcome> outcome) {
        return switch (movement) {
            case RESERVE -> {
                if (existing.availableQuantity() < quantity) {
                    outcome.set(new InventoryMutationOutcome.InsufficientStock(
                            sku, existing.availableQuantity(), quantity));
                    yield existing;
                }
                final InventorySnapshot updated = snapshot(
                        sku,
                        existing,
                        existing.availableQuantity() - quantity,
                        Math.addExact(existing.reservedQuantity(), quantity),
                        existing.allocatedQuantity());
                outcome.set(new InventoryMutationOutcome.Applied(updated));
                yield updated;
            }
            case RELEASE -> {
                if (existing.reservedQuantity() < quantity) {
                    outcome.set(new InventoryMutationOutcome.InsufficientReservation(
                            sku, existing.reservedQuantity(), quantity));
                    yield existing;
                }
                final InventorySnapshot updated = snapshot(
                        sku,
                        existing,
                        Math.addExact(existing.availableQuantity(), quantity),
                        existing.reservedQuantity() - quantity,
                        existing.allocatedQuantity());
                outcome.set(new InventoryMutationOutcome.Applied(updated));
                yield updated;
            }
            case ALLOCATE -> {
                if (existing.availableQuantity() < quantity) {
                    outcome.set(new InventoryMutationOutcome.InsufficientStock(
                            sku, existing.availableQuantity(), quantity));
                    yield existing;
                }
                final InventorySnapshot updated = snapshot(
                        sku,
                        existing,
                        existing.availableQuantity() - quantity,
                        existing.reservedQuantity(),
                        Math.addExact(existing.allocatedQuantity(), quantity));
                outcome.set(new InventoryMutationOutcome.Applied(updated));
                yield updated;
            }
        };
    }

    private InventorySnapshot snapshot(
            final String sku,
            final InventorySnapshot existing,
            final int available,
            final int reserved,
            final int allocated) {
        return new InventorySnapshot(
                sku, existing.name(), available, reserved, allocated, existing.version() + 1L, clock.instant());
    }

    private enum Movement {
        RESERVE,
        RELEASE,
        ALLOCATE
    }
}