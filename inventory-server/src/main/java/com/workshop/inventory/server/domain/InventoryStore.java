package com.workshop.inventory.server.domain;

import java.util.List;
import java.util.Optional;

/**
 * Contract for shard-local atomic inventory operations.
 *
 * <p>Implementations must be thread-safe and enforce compare-and-set atomicity without exposing
 * mutable internal state.
 */
public interface InventoryStore {

    /**
     * Creates a new product atomically and records the result against a retry key.
     *
     * @param idempotencyKey caller deduplication key
     * @param sku non-blank product identifier
     * @param name non-blank display name
     * @param initialQuantity non-negative opening balance
     * @return applied, duplicate, or product-already-exists outcome
     */
    InventoryMutationOutcome createProduct(String idempotencyKey, String sku, String name, int initialQuantity);

    /**
     * Seeds or replenishes stock for the given SKU.
     *
     * @param sku non-blank SKU identifier
     * @param quantityToAdd positive unit count to add
     * @return updated immutable snapshot
     */
    InventorySnapshot replenish(String sku, int quantityToAdd);

    /**
     * Replenishes stock once for an idempotency key.
     *
     * @param idempotencyKey caller deduplication key
     * @param sku non-blank SKU identifier
     * @param quantityToAdd positive unit count to add
     * @return applied or duplicate outcome
     */
    InventoryMutationOutcome replenish(String idempotencyKey, String sku, int quantityToAdd);

    /**
     * Attempts to reserve units atomically for an idempotent command.
     *
     * @param sku non-blank SKU identifier
     * @param quantity positive quantity to reserve
     * @param idempotencyKey non-blank caller deduplication key
     * @return sealed outcome indicating reservation, insufficient stock, or duplicate replay
     */
    ReservationOutcome reserve(String sku, int quantity, String idempotencyKey);

    /**
     * Reserves available units while optionally checking the product version.
     *
     * @param sku non-blank SKU identifier
     * @param quantity positive unit count to reserve
     * @param idempotencyKey caller deduplication key
     * @param expectedVersion expected version, or zero to disable the check
     * @return applied, duplicate, insufficient-stock, missing-product, or version-conflict outcome
     */
    InventoryMutationOutcome reserve(String sku, int quantity, String idempotencyKey, long expectedVersion);

    /**
     * Releases reserved units back to availability.
     *
     * @param sku non-blank SKU identifier
     * @param quantity positive unit count to release
     * @param idempotencyKey caller deduplication key
     * @param expectedVersion expected version, or zero to disable the check
     * @return applied, duplicate, insufficient-reservation, missing-product, or version-conflict outcome
     */
    InventoryMutationOutcome release(String sku, int quantity, String idempotencyKey, long expectedVersion);

    /**
     * Moves available units into the allocated quantity.
     *
     * @param sku non-blank SKU identifier
     * @param quantity positive unit count to allocate
     * @param idempotencyKey caller deduplication key
     * @param expectedVersion expected version, or zero to disable the check
     * @return applied, duplicate, insufficient-stock, missing-product, or version-conflict outcome
     */
    InventoryMutationOutcome allocate(String sku, int quantity, String idempotencyKey, long expectedVersion);

    /**
     * Looks up the latest snapshot for a SKU without mutating state.
     *
     * @param sku non-blank SKU identifier
     * @return optional snapshot if the SKU exists on this shard
     */
    Optional<InventorySnapshot> inspect(String sku);

    /**
     * Lists local products in deterministic SKU order.
     *
     * @param skuPrefix optional prefix filter, empty for all records
     * @return immutable snapshots matching the prefix
     */
    List<InventorySnapshot> list(String skuPrefix);

    /**
     * Completes any outstanding durable writes before the owning shard is deregistered.
     *
     * <p>Implementations that commit synchronously have no pending work and may retain the no-op
     * default. Implementations with buffered persistence must make this operation thread-safe and
     * fail if the final durable state cannot be confirmed.</p>
     */
    default void flush() {
        // Synchronous stores have no pending writes.
    }
}
