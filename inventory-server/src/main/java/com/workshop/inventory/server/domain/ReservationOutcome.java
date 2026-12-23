package com.workshop.inventory.server.domain;

import java.util.Objects;

/**
 * Sealed outcome hierarchy representing the result of an inventory reservation attempt.
 */
public sealed interface ReservationOutcome
        permits ReservationOutcome.Reserved, ReservationOutcome.InsufficientStock, ReservationOutcome.DuplicateIgnored {

    /**
     * Converts the expanded inventory result to the original reservation contract.
     *
     * @param outcome result of the version-aware stock mutator
     * @param idempotencyKey caller retry key
     * @param sku requested product identifier
     * @param quantity requested unit count
     * @return legacy reservation result
     * @throws IllegalStateException if the expanded result cannot be produced by a reservation request
     */
    static ReservationOutcome fromMutation(
            final InventoryMutationOutcome outcome,
            final String idempotencyKey,
            final String sku,
            final int quantity) {
        Objects.requireNonNull(outcome, "outcome must not be null");
        final ReservationOutcome result;
        if (outcome instanceof InventoryMutationOutcome.Applied applied) {
            result = new Reserved(applied.snapshot());
        } else if (outcome instanceof InventoryMutationOutcome.Duplicate duplicate) {
            result = new DuplicateIgnored(idempotencyKey, duplicate.snapshot());
        } else if (outcome instanceof InventoryMutationOutcome.InsufficientStock insufficient) {
            result = new InsufficientStock(insufficient.sku(), insufficient.available(), insufficient.requested());
        } else if (outcome instanceof InventoryMutationOutcome.ProductNotFound) {
            result = new InsufficientStock(sku, 0, quantity);
        } else {
            throw new IllegalStateException("Unexpected outcome for legacy reservation: " + outcome.getClass().getSimpleName());
        }
        return result;
    }

    /**
     * Indicates that the requested quantity was atomically reserved.
     *
     * @param snapshot resulting inventory state after reservation
     */
    record Reserved(InventorySnapshot snapshot) implements ReservationOutcome {
        /** Validates that {@code snapshot} is non-null. */
        public Reserved {
            Objects.requireNonNull(snapshot, "snapshot must not be null");
        }
    }

    /**
     * Indicates that available stock was lower than the requested quantity.
     *
     * @param sku stock-keeping unit identifier
     * @param available current unreserved quantity
     * @param requested quantity requested by the caller
     */
    record InsufficientStock(String sku, int available, int requested) implements ReservationOutcome {
        /** Validates invariants for insufficient stock details. */
        public InsufficientStock {
            if (sku == null || sku.isBlank()) {
                throw new IllegalArgumentException("sku must not be blank");
            }
            if (available < 0 || requested <= 0) {
                throw new IllegalArgumentException("available must be >= 0 and requested must be > 0");
            }
        }
    }

    /**
     * Indicates that an identical idempotency key was already processed on this shard.
     *
     * @param idempotencyKey client-supplied deduplication key
     * @param priorOutcome original outcome replayed to the caller
     */
    record DuplicateIgnored(String idempotencyKey, InventorySnapshot priorOutcome) implements ReservationOutcome {
        /** Validates non-blank key and non-null prior snapshot. */
        public DuplicateIgnored {
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                throw new IllegalArgumentException("idempotencyKey must not be blank");
            }
            Objects.requireNonNull(priorOutcome, "priorOutcome must not be null");
        }
    }
}
