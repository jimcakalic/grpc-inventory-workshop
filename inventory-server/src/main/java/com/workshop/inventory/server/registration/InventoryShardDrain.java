package com.workshop.inventory.server.registration;

import com.workshop.inventory.server.domain.InventoryMutationAdmission;
import com.workshop.inventory.server.domain.InventoryStore;
import java.time.Duration;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Coordinates mutation admission closure and persistence flushing before registry deregistration.
 *
 * <p>The admission gate is shared with the RPC dispatcher and gRPC server lifecycle. Waiting is bounded;
 * the gRPC server then applies its own bounded graceful transport shutdown for remaining RPCs.</p>
 */
@SuppressWarnings("PMD.GuardLogStatement")
public final class InventoryShardDrain {

    private static final Logger LOG = LoggerFactory.getLogger(InventoryShardDrain.class);

    private final InventoryMutationAdmission admission;
    private final InventoryStore store;
    private final ShardIdentity identity;
    private final Duration waitLimit;

    /**
     * Creates the orderly shard drain coordinator.
     *
     * @param admission mutation gate shared with RPC handling
     * @param store persistence boundary flushed before deregistration
     * @param identity registered shard identity for operational messages
     * @param waitMillis maximum wait for admitted inventory mutations
     */
    public InventoryShardDrain(
            final InventoryMutationAdmission admission,
            final InventoryStore store,
            final ShardIdentity identity,
            final long waitMillis) {
        this.admission = Objects.requireNonNull(admission, "admission must not be null");
        this.store = Objects.requireNonNull(store, "store must not be null");
        this.identity = Objects.requireNonNull(identity, "identity must not be null");
        if (waitMillis <= 0) {
            throw new IllegalArgumentException("waitMillis must be positive");
        }
        this.waitLimit = Duration.ofMillis(waitMillis);
    }

    /**
     * Closes mutation admission, waits within the configured bound, and flushes before registry removal.
     */
    public void prepareForDeregistration() {
        admission.beginDrain();
        if (!admission.awaitDrained(waitLimit)) {
            LOG.warn("Shard '{}' still has admitted mutations after the {} ms drain window",
                    identity.instanceId(), waitLimit.toMillis());
        }
        try {
            store.flush();
        } catch (IllegalStateException | SecurityException exception) {
            LOG.error("Unable to flush inventory state for shard '{}' during shutdown",
                    identity.instanceId(), exception);
        }
    }
}