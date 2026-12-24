package com.workshop.inventory.server.domain;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Serializes shard mutations around an in-memory domain store and commits complete snapshots before success returns.
 *
 * <p>A commit lock keeps the product ledger and retry state at the same commit point.
 * A persistence error poisons this instance: later commands fail closed instead of serving state that was not
 * durably acknowledged. The journal must be owned by only one shard process. The method count follows the
 * {@link InventoryStore} contract, whose separate operations preserve explicit mutation semantics.</p>
 */
@SuppressWarnings("PMD.TooManyMethods")
public final class PersistentInventoryStore implements InventoryStore {

    private final InMemoryInventoryStore delegate;
    private final InventorySnapshotJournal journal;
    private final ReentrantLock commitLock = new ReentrantLock();
    private IllegalStateException failedCommit;

    /**
     * Restores the latest complete state or starts with an empty in-memory store.
     *
     * @param delegate state engine used for inventory domain invariants
     * @param journal atomic local snapshot writer
     */
    public PersistentInventoryStore(final InMemoryInventoryStore delegate, final InventorySnapshotJournal journal) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
        this.journal = Objects.requireNonNull(journal, "journal must not be null");
        journal.load().ifPresent(state -> delegate.stateAccess().restoreState(state));
    }

    /** {@inheritDoc} */
    @Override
    public InventoryMutationOutcome createProduct(
            final String idempotencyKey, final String sku, final String name, final int initialQuantity) {
        return mutate(
                () -> delegate.createProduct(idempotencyKey, sku, name, initialQuantity),
                outcome -> outcome instanceof InventoryMutationOutcome.Applied);
    }

    /** {@inheritDoc} */
    @Override
    public InventorySnapshot replenish(final String sku, final int quantityToAdd) {
        return mutate(() -> delegate.replenish(sku, quantityToAdd), snapshot -> true);
    }

    /** {@inheritDoc} */
    @Override
    public InventoryMutationOutcome replenish(
            final String idempotencyKey, final String sku, final int quantityToAdd) {
        return mutate(
                () -> delegate.replenish(idempotencyKey, sku, quantityToAdd),
                outcome -> outcome instanceof InventoryMutationOutcome.Applied);
    }

    /** {@inheritDoc} */
    @Override
    public ReservationOutcome reserve(
            final String sku, final int quantity, final String idempotencyKey) {
        return mutate(
                () -> delegate.reserve(sku, quantity, idempotencyKey),
                outcome -> outcome instanceof ReservationOutcome.Reserved);
    }

    /** {@inheritDoc} */
    @Override
    public InventoryMutationOutcome reserve(
            final String sku, final int quantity, final String idempotencyKey, final long expectedVersion) {
        return mutate(
                () -> delegate.reserve(sku, quantity, idempotencyKey, expectedVersion),
                outcome -> outcome instanceof InventoryMutationOutcome.Applied);
    }

    /** {@inheritDoc} */
    @Override
    public InventoryMutationOutcome release(
            final String sku, final int quantity, final String idempotencyKey, final long expectedVersion) {
        return mutate(
                () -> delegate.release(sku, quantity, idempotencyKey, expectedVersion),
                outcome -> outcome instanceof InventoryMutationOutcome.Applied);
    }

    /** {@inheritDoc} */
    @Override
    public InventoryMutationOutcome allocate(
            final String sku, final int quantity, final String idempotencyKey, final long expectedVersion) {
        return mutate(
                () -> delegate.allocate(sku, quantity, idempotencyKey, expectedVersion),
                outcome -> outcome instanceof InventoryMutationOutcome.Applied);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<InventorySnapshot> inspect(final String sku) {
        return locked(() -> delegate.inspect(sku));
    }

    /** {@inheritDoc} */
    @Override
    public List<InventorySnapshot> list(final String skuPrefix) {
        return locked(() -> delegate.list(skuPrefix));
    }

    /** {@inheritDoc} */
    @Override
    public void flush() {
        locked(() -> {
            ensureWritable();
            return null;
        });
    }

    private <T> T mutate(final Supplier<T> operation, final Predicate<T> changed) {
        return locked(() -> {
            ensureWritable();
            final T outcome = operation.get();
            if (changed.test(outcome)) {
                persistCommittedState();
            }
            return outcome;
        });
    }

    private <T> T locked(final Supplier<T> operation) {
        commitLock.lock();
        try {
            return operation.get();
        } finally {
            commitLock.unlock();
        }
    }

    private void persistCommittedState() {
        try {
            journal.write(delegate.stateAccess().exportState());
        } catch (IllegalStateException exception) {
            failedCommit = exception;
            throw new IllegalStateException("Durable inventory commit failed; shard mutations are disabled", exception);
        }
    }

    private void ensureWritable() {
        if (failedCommit != null) {
            throw new IllegalStateException("Durable inventory store is unavailable", failedCommit);
        }
    }
}