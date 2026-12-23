package com.workshop.inventory.server.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable memento representing the observable state of a single inventory SKU at a point in time.
 *
 * @param sku non-blank stock-keeping unit identifier
 * @param name display name retained from product creation
 * @param availableQuantity current non-negative available unit count
 * @param reservedQuantity current non-negative reserved unit count
 * @param allocatedQuantity current non-negative allocated unit count
 * @param version monotonically increasing revision number for optimistic concurrency
 * @param updatedAt timestamp of the most recent committed mutation
 */
public record InventorySnapshot(
        String sku,
        String name,
        int availableQuantity,
        int reservedQuantity,
        int allocatedQuantity,
        long version,
        Instant updatedAt) {

    /**
     * Preserves the original stock-only constructor for domain callers that have no product name.
     *
     * @param sku non-blank stock-keeping unit identifier
     * @param availableQuantity current available unit count
     * @param version monotonically increasing revision number
     * @param updatedAt timestamp of the most recent mutation
     */
    public InventorySnapshot(
            final String sku,
            final int availableQuantity,
            final long version,
            final Instant updatedAt) {
        this(sku, sku, availableQuantity, 0, 0, version, updatedAt);
    }

    /**
     * Validates memento invariants upon construction.
     *
     * @throws IllegalArgumentException if {@code sku} is blank, quantity is negative, or version is negative
     */
    public InventorySnapshot {
        if (sku == null || sku.isBlank()) {
            throw new IllegalArgumentException("sku must not be blank");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        if (availableQuantity < 0) {
            throw new IllegalArgumentException("availableQuantity must not be negative");
        }
        if (reservedQuantity < 0) {
            throw new IllegalArgumentException("reservedQuantity must not be negative");
        }
        if (allocatedQuantity < 0) {
            throw new IllegalArgumentException("allocatedQuantity must not be negative");
        }
        if (version < 0) {
            throw new IllegalArgumentException("version must not be negative");
        }
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }
}
