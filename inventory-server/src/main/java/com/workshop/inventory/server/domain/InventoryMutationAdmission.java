package com.workshop.inventory.server.domain;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Supplier;
import com.workshop.transport.server.RequestAdmission;
import com.workshop.transport.server.RequestDrainingException;

/**
 * Closes mutation admission atomically and waits for admitted commands to leave their critical work.
 *
 * <p>The lock protects admission and the active count; command execution occurs outside the lock. The collaborator
 * is safe to share across gRPC request threads and is intended to be closed once during shard shutdown.</p>
 */
public final class InventoryMutationAdmission {

    private final RequestAdmission requestAdmission;

    /** Creates an open admission gate for a newly starting shard. */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public InventoryMutationAdmission() {
        this.requestAdmission = new RequestAdmission();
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
        try {
            return requestAdmission.execute(operation);
        } catch (RequestDrainingException exception) {
            throw new InventoryShardDrainingException(exception);
        }
    }

    /** Prevents all subsequent mutation operations from entering. */
    public void beginDrain() {
        requestAdmission.beginDrain();
    }

    /**
     * Waits up to the supplied bound for all previously admitted commands to complete.
     *
     * @param timeout maximum wait duration
     * @return true when all admitted mutations completed, false when the bound elapsed or the wait was interrupted
     */
    @SuppressWarnings("PMD.DoNotUseThreads")
    public boolean awaitDrained(final Duration timeout) {
        return requestAdmission.awaitDrained(Objects.requireNonNull(timeout, "timeout must not be null"));
    }
}