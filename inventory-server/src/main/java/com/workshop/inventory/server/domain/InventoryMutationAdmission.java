package com.workshop.inventory.server.domain;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Closes mutation admission atomically and waits for admitted commands to leave their critical work.
 *
 * <p>The lock protects admission and the active count; command execution occurs outside the lock. The collaborator
 * is safe to share across gRPC request threads and is intended to be closed once during shard shutdown.</p>
 */
public final class InventoryMutationAdmission {

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition drained = lock.newCondition();
    private boolean accepting = true;
    private int activeMutations;

    /** Creates an open admission gate for a newly starting shard. */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public InventoryMutationAdmission() {
    }


    /**
     * Executes a mutation only if it was admitted before draining began.
     *
     * @param operation domain mutation
     * @param <T> mutation result
     * @return operation result
     * @throws InventoryShardDrainingException when admission is closed
     */
    public <T> T execute(final Supplier<T> operation) {
        Objects.requireNonNull(operation, "operation must not be null");
        lock.lock();
        try {
            if (!accepting) {
                throw new InventoryShardDrainingException();
            }
            activeMutations++;
        } finally {
            lock.unlock();
        }
        try {
            return operation.get();
        } finally {
            completeMutation();
        }
    }

    /** Prevents all subsequent mutation operations from entering. */
    public void beginDrain() {
        lock.lock();
        try {
            accepting = false;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Waits up to the supplied bound for all previously admitted commands to complete.
     *
     * @param timeout maximum wait duration
     * @return true when all admitted mutations completed, false when the bound elapsed or the wait was interrupted
     */
    @SuppressWarnings("PMD.DoNotUseThreads")
    public boolean awaitDrained(final Duration timeout) {
        Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must not be negative");
        }
        long remainingNanos = timeout.toNanos();
        boolean interrupted = false;
        lock.lock();
        try {
            while (activeMutations > 0 && remainingNanos > 0) {
                try {
                    remainingNanos = drained.awaitNanos(remainingNanos);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    interrupted = true;
                    remainingNanos = 0;
                }
            }
            return !interrupted && activeMutations == 0;
        } finally {
            lock.unlock();
        }
    }

    private void completeMutation() {
        lock.lock();
        try {
            activeMutations--;
            if (activeMutations == 0) {
                drained.signalAll();
            }
        } finally {
            lock.unlock();
        }
    }
}