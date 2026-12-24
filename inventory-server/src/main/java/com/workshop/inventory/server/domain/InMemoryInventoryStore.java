package com.workshop.inventory.server.domain;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * In-memory facade coordinating dedicated product and stock mutation collaborators.
 *
 * <p>Thread-safety guarantee: per-SKU mutations are linearized via {@link ConcurrentHashMap#compute}
 * and paired with {@link IdempotencyTracker} to guarantee at-most-once deduction per key.
 */
@SuppressWarnings("PMD.TooManyMethods")
public final class InMemoryInventoryStore implements InventoryStore {

    private final InventoryProductMutator productMutator;
    private final InventoryStockMutator stockMutator;

    /**
     * Creates a new in-memory inventory store with shared shard state.
     *
     * @param tracker tracker used to deduplicate retried inventory commands
     * @param clock time source for snapshot timestamps
     */
    public InMemoryInventoryStore(final IdempotencyTracker tracker, final Clock clock) {
        final ConcurrentMap<String, InventorySnapshot> ledger = new ConcurrentHashMap<>();
        this.productMutator = new InventoryProductMutator(ledger, tracker, clock);
        this.stockMutator = new InventoryStockMutator(ledger, tracker, clock);
    }

    /**
     * Creates a product unless its SKU already exists, deduplicating retries by command key.
     *
     * @param idempotencyKey caller retry key
     * @param sku product identifier
     * @param name product display name
     * @param initialQuantity opening available units
     * @return operation outcome with the resulting product snapshot when applied
     */
    @Override
    public InventoryMutationOutcome createProduct(
            final String idempotencyKey,
            final String sku,
            final String name,
            final int initialQuantity) {
        return productMutator.createProduct(idempotencyKey, sku, name, initialQuantity);
    }

    /**
     * Seeds or replenishes stock without a caller retry key.
     *
     * @param sku non-blank product identifier
     * @param quantityToAdd positive unit count
     * @return updated product snapshot
     */
    @Override
    public InventorySnapshot replenish(final String sku, final int quantityToAdd) {
        return productMutator.replenish(sku, quantityToAdd);
    }

    /**
     * Replenishes stock once for the supplied idempotency key.
     *
     * @param idempotencyKey caller retry key
     * @param sku product identifier
     * @param quantityToAdd positive unit count
     * @return applied or replayed outcome
     */
    @Override
    public InventoryMutationOutcome replenish(
            final String idempotencyKey,
            final String sku,
            final int quantityToAdd) {
        return productMutator.replenish(idempotencyKey, sku, quantityToAdd);
    }

    /**
     * Preserves the original reserve result contract for domain consumers.
     *
     * @param sku product identifier
     * @param quantity positive unit count
     * @param idempotencyKey caller retry key
     * @return reservation, duplicate replay, or insufficient-stock outcome
     */
    @Override
    public ReservationOutcome reserve(final String sku, final int quantity, final String idempotencyKey) {
        return ReservationOutcome.fromMutation(
                stockMutator.reserve(sku, quantity, idempotencyKey, 0L), idempotencyKey, sku, quantity);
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
    @Override
    public InventoryMutationOutcome reserve(
            final String sku,
            final int quantity,
            final String idempotencyKey,
            final long expectedVersion) {
        return stockMutator.reserve(sku, quantity, idempotencyKey, expectedVersion);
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
    @Override
    public InventoryMutationOutcome release(
            final String sku,
            final int quantity,
            final String idempotencyKey,
            final long expectedVersion) {
        return stockMutator.release(sku, quantity, idempotencyKey, expectedVersion);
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
    @Override
    public InventoryMutationOutcome allocate(
            final String sku,
            final int quantity,
            final String idempotencyKey,
            final long expectedVersion) {
        return stockMutator.allocate(sku, quantity, idempotencyKey, expectedVersion);
    }

    /**
     * Looks up a product without exposing the internal ledger.
     *
     * @param sku product identifier
     * @return optional snapshot
     */
    @Override
    public Optional<InventorySnapshot> inspect(final String sku) {
        return productMutator.inspect(sku);
    }

    /**
     * Returns deterministic local product snapshots matching the prefix.
     *
     * @param skuPrefix SKU prefix; an empty prefix selects all products
     * @return sorted immutable snapshots
     */
    @Override
    public List<InventorySnapshot> list(final String skuPrefix) {
        return productMutator.list(skuPrefix);
    }

    /* default */
    InventoryProductMutator stateAccess() {
        return productMutator;
    }

}
