package com.workshop.inventory.server.domain;

import java.util.List;
import java.util.Objects;

/**
 * Immutable memento containing a shard's product ledger and matching retry history as one state boundary.
 *
 * @param products current committed product snapshots
 * @param retryRecords retry results with their original expiration timestamps
 */
public record InventoryStoreState(
        List<InventorySnapshot> products,
        List<IdempotencyTracker.RecordedMutation> retryRecords) {

    /** Validates and defensively copies all state collections. */
    public InventoryStoreState {
        products = List.copyOf(Objects.requireNonNull(products, "products must not be null"));
        retryRecords = List.copyOf(Objects.requireNonNull(retryRecords, "retryRecords must not be null"));
    }
}