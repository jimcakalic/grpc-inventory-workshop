package com.workshop.inventory.server.domain;

import java.util.Objects;

/**
 * Immutable result mementos shared by inventory mutations and their gRPC adapters.
 */
public sealed interface InventoryMutationOutcome
        permits InventoryMutationOutcome.Applied,
                InventoryMutationOutcome.Duplicate,
                InventoryMutationOutcome.InsufficientStock,
                InventoryMutationOutcome.InsufficientReservation,
                InventoryMutationOutcome.VersionConflict,
                InventoryMutationOutcome.ProductAlreadyExists,
                InventoryMutationOutcome.ProductNotFound {

    /**
     * Carries the snapshot produced by a successful state change.
     *
     * @param snapshot resulting product state
     */
    record Applied(InventorySnapshot snapshot) implements InventoryMutationOutcome {
        /** Validates the resulting product snapshot. */
        public Applied {
            Objects.requireNonNull(snapshot, "snapshot must not be null");
        }
    }

    /**
     * Carries the original snapshot when a mutation key has already been processed.
     *
     * @param snapshot prior successful product state
     */
    record Duplicate(InventorySnapshot snapshot) implements InventoryMutationOutcome {
        /** Validates the replayed snapshot. */
        public Duplicate {
            Objects.requireNonNull(snapshot, "snapshot must not be null");
        }
    }

    /**
     * Describes a request that exceeds available stock.
     *
     * @param sku affected product identifier
     * @param available available units at evaluation time
     * @param requested requested units
     */
    record InsufficientStock(String sku, int available, int requested) implements InventoryMutationOutcome {
        /** Validates stock shortage details. */
        public InsufficientStock {
            requireSku(sku);
            if (available < 0 || requested <= 0) {
                throw new IllegalArgumentException("available must be >= 0 and requested must be > 0");
            }
        }
    }

    /**
     * Describes a release request that exceeds the reserved balance.
     *
     * @param sku affected product identifier
     * @param reserved units currently reserved
     * @param requested units requested for release
     */
    record InsufficientReservation(String sku, int reserved, int requested) implements InventoryMutationOutcome {
        /** Validates reservation shortage details. */
        public InsufficientReservation {
            requireSku(sku);
            if (reserved < 0 || requested <= 0) {
                throw new IllegalArgumentException("reserved must be >= 0 and requested must be > 0");
            }
        }
    }

    /**
     * Describes a failed optimistic concurrency check.
     *
     * @param sku affected product identifier
     * @param expectedVersion caller's version
     * @param actualVersion current product version
     */
    record VersionConflict(String sku, long expectedVersion, long actualVersion) implements InventoryMutationOutcome {
        /** Validates optimistic concurrency details. */
        public VersionConflict {
            requireSku(sku);
            if (expectedVersion <= 0 || actualVersion < 0) {
                throw new IllegalArgumentException("expectedVersion must be positive and actualVersion non-negative");
            }
        }
    }

    /**
     * Describes an attempt to create a product whose SKU already exists.
     *
     * @param sku existing product identifier
     */
    record ProductAlreadyExists(String sku) implements InventoryMutationOutcome {
        /** Validates the conflicting product identifier. */
        public ProductAlreadyExists {
            requireSku(sku);
        }
    }

    /**
     * Describes a mutation targeting a missing product.
     *
     * @param sku missing product identifier
     */
    record ProductNotFound(String sku) implements InventoryMutationOutcome {
        /** Validates the missing product identifier. */
        public ProductNotFound {
            requireSku(sku);
        }
    }

    private static void requireSku(final String sku) {
        if (sku == null || sku.isBlank()) {
            throw new IllegalArgumentException("sku must not be blank");
        }
    }
}