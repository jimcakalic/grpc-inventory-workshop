package com.workshop.inventory.server.grpc;

import com.workshop.grpc.inventory.proto.ProductRecord;
import com.workshop.inventory.server.domain.InventorySnapshot;
import com.workshop.inventory.server.registration.ShardIdentity;
import java.util.Objects;

/**
 * Maps an immutable shard snapshot to the generated protobuf product boundary.
 */
public final class InventoryProductMapper {

    private final ShardIdentity identity;

    /**
     * Creates a mapper that tags product responses with this shard's registry identity.
     *
     * @param identity validated shard identity
     */
    public InventoryProductMapper(final ShardIdentity identity) {
        this.identity = Objects.requireNonNull(identity, "identity must not be null");
    }

    /**
     * Converts all quantity, revision, and pod fields without exposing the mutable store.
     *
     * @param snapshot immutable inventory state
     * @return protobuf product memento
     */
    public ProductRecord map(final InventorySnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        return ProductRecord.newBuilder()
                .setSku(snapshot.sku())
                .setName(snapshot.name())
                .setAvailable(snapshot.availableQuantity())
                .setReserved(snapshot.reservedQuantity())
                .setAllocated(snapshot.allocatedQuantity())
                .setVersion(snapshot.version())
                .setServedByPod(identity.instanceId())
                .build();
    }
}