package com.workshop.inventory.server.domain;

import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Owns create, replenish, and read operations for the shared shard product ledger.
 *
 * <p>Product writes use per-SKU concurrent-map computations and idempotency-key locking.</p>
 */
public final class InventoryProductMutator {

    private static final Logger LOG = LoggerFactory.getLogger(InventoryProductMutator.class);

    private final ConcurrentMap<String, InventorySnapshot> ledger;
    private final IdempotencyTracker tracker;
    private final Clock clock;

    /**
     * Creates a product mutator over the inventory shard's shared state.
     *
     * @param ledger concurrent shard-local product map
     * @param tracker mutation retry tracker
     * @param clock timestamp source
     */
    public InventoryProductMutator(
            final ConcurrentMap<String, InventorySnapshot> ledger,
            final IdempotencyTracker tracker,
            final Clock clock) {
        this.ledger = Objects.requireNonNull(ledger, "ledger must not be null");
        this.tracker = Objects.requireNonNull(tracker, "tracker must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Creates a named product and prevents duplicate command execution.
     *
     * @param idempotencyKey caller retry key
     * @param sku product identifier
     * @param name display name
     * @param initialQuantity non-negative opening balance
     * @return applied, duplicate, or product-already-exists outcome
     */
    public InventoryMutationOutcome createProduct(
            final String idempotencyKey,
            final String sku,
            final String name,
            final int initialQuantity) {
        final InventoryProductCommand.Create command =
                new InventoryProductCommand.Create(idempotencyKey, sku, name, initialQuantity);
        final String commandKey = String.join(
                ".",
                "create",
                Base64.getUrlEncoder().withoutPadding().encodeToString(command.sku().getBytes(StandardCharsets.UTF_8)),
                Base64.getUrlEncoder().withoutPadding().encodeToString(command.name().getBytes(StandardCharsets.UTF_8)),
                Integer.toString(command.initialQuantity()),
                Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(command.idempotencyKey().getBytes(StandardCharsets.UTF_8)));
        return tracker.executeOnce(commandKey, () -> {
            final AtomicReference<InventoryMutationOutcome> outcome = new AtomicReference<>();
            ledger.compute(command.sku(), (key, existing) -> {
                final InventorySnapshot updated;
                if (existing != null) {
                    outcome.set(new InventoryMutationOutcome.ProductAlreadyExists(key));
                    updated = existing;
                } else {
                    updated = new InventorySnapshot(key, command.name(), command.initialQuantity(), 0, 0, 1L, clock.instant());
                    outcome.set(new InventoryMutationOutcome.Applied(updated));
                }
                return updated;
            });
            return outcome.get();
        });
    }

    /**
     * Replenishes a product without a client retry key.
     *
     * @param sku product identifier
     * @param quantity positive unit count
     * @return updated product snapshot
     */
    @SuppressWarnings("PMD.GuardLogStatement")
    public InventorySnapshot replenish(final String sku, final int quantity) {
        final InventoryProductCommand.Replenish command = new InventoryProductCommand.Replenish(sku, quantity);
        final InventorySnapshot updated = ledger.compute(
                command.sku(), (key, existing) -> replenished(key, existing, command.quantity()));
        LOG.info("Replenished sku={} qtyAdded={} newBalance={} version={}",
                command.sku(), command.quantity(), updated.availableQuantity(), updated.version());
        return updated;
    }

    /**
     * Replenishes a product once for the supplied client retry key.
     *
     * @param idempotencyKey caller retry key
     * @param sku product identifier
     * @param quantity positive unit count
     * @return applied or replayed outcome
     */
    public InventoryMutationOutcome replenish(
            final String idempotencyKey,
            final String sku,
            final int quantity) {
        final InventoryProductCommand.ReplenishOnce command =
                new InventoryProductCommand.ReplenishOnce(idempotencyKey, sku, quantity);
        final String commandKey = String.join(
                ".",
                "replenish",
                Base64.getUrlEncoder().withoutPadding().encodeToString(command.sku().getBytes(StandardCharsets.UTF_8)),
                Integer.toString(command.quantity()),
                Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(command.idempotencyKey().getBytes(StandardCharsets.UTF_8)));
        return tracker.executeOnce(commandKey, () -> {
            final AtomicReference<InventoryMutationOutcome> outcome = new AtomicReference<>();
            ledger.compute(command.sku(), (key, existing) -> {
                final InventorySnapshot updated = replenished(key, existing, command.quantity());
                outcome.set(new InventoryMutationOutcome.Applied(updated));
                return updated;
            });
            return outcome.get();
        });
    }

    /**
     * Inspects a single product without exposing mutable ledger state.
     *
     * @param sku product identifier
     * @return optional immutable snapshot
     */
    public Optional<InventorySnapshot> inspect(final String sku) {
        final InventoryProductCommand.Inspect command = new InventoryProductCommand.Inspect(sku);
        return Optional.ofNullable(ledger.get(command.sku()));
    }

    /**
     * Lists local products in deterministic SKU order.
     *
     * @param skuPrefix product prefix; empty selects all products
     * @return immutable, sorted snapshots
     */
    public List<InventorySnapshot> list(final String skuPrefix) {
        Objects.requireNonNull(skuPrefix, "skuPrefix must not be null");
        return ledger.values().stream()
                .filter(snapshot -> snapshot.sku().startsWith(skuPrefix))
                .sorted(Comparator.comparing(InventorySnapshot::sku))
                .toList();
    }

    /**
     * Exports products and their associated retry records as one immutable recovery memento.
     *
     * @return deterministically ordered shard state
     */
    public InventoryStoreState exportState() {
        final List<InventorySnapshot> products = new ArrayList<>(ledger.values());
        products.sort(Comparator.comparing(InventorySnapshot::sku));
        return new InventoryStoreState(products, tracker.exportRecords());
    }

    /**
     * Restores validated products and retry history before the store is exposed to RPC requests.
     *
     * @param state complete state loaded from the local snapshot journal
     */
    public void restoreState(final InventoryStoreState state) {
        Objects.requireNonNull(state, "state must not be null");
        if (!ledger.isEmpty()) {
            throw new IllegalStateException("Inventory state can only be restored into an empty store");
        }
        final Set<String> skus = new HashSet<>();
        state.products().forEach(product -> {
            if (!skus.add(product.sku())) {
                throw new IllegalArgumentException("Duplicate product SKU in persisted state: " + product.sku());
            }
        });
        tracker.restoreRecords(state.retryRecords());
        state.products().forEach(product -> ledger.put(product.sku(), product));
    }

    private InventorySnapshot replenished(
            final String sku,
            final InventorySnapshot existing,
            final int quantity) {
        final InventorySnapshot updated;
        if (existing == null) {
            updated = new InventorySnapshot(sku, sku, quantity, 0, 0, 1L, clock.instant());
        } else {
            updated = new InventorySnapshot(
                    sku,
                    existing.name(),
                    Math.addExact(existing.availableQuantity(), quantity),
                    existing.reservedQuantity(),
                    existing.allocatedQuantity(),
                    existing.version() + 1L,
                    clock.instant());
        }
        return updated;
    }

}