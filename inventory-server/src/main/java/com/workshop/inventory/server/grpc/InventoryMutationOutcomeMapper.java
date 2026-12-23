package com.workshop.inventory.server.grpc;

import com.workshop.inventory.server.domain.InventoryMutationOutcome;
import io.grpc.Status;
import java.util.Objects;

/**
 * Translates domain mutation outcomes into transport statuses and product mementos.
 */
public final class InventoryMutationOutcomeMapper {

    private final InventoryProductMapper productMapper;

    /**
     * Creates an outcome mapper using the shard-aware product mapper.
     *
     * @param productMapper protobuf product boundary mapper
     */
    public InventoryMutationOutcomeMapper(final InventoryProductMapper productMapper) {
        this.productMapper = Objects.requireNonNull(productMapper, "productMapper must not be null");
    }

    /**
     * Maps each domain success or rejection to the corresponding gRPC status.
     *
     * @param outcome immutable domain result
     * @return validated transport result
     */
    public InventoryCommandResult map(final InventoryMutationOutcome outcome) {
        Objects.requireNonNull(outcome, "outcome must not be null");
        final InventoryCommandResult result;
        if (outcome instanceof InventoryMutationOutcome.Applied applied) {
            result = new InventoryCommandResult(Status.OK, productMapper.map(applied.snapshot()), false);
        } else if (outcome instanceof InventoryMutationOutcome.Duplicate duplicate) {
            result = new InventoryCommandResult(Status.OK, productMapper.map(duplicate.snapshot()), true);
        } else if (outcome instanceof InventoryMutationOutcome.InsufficientStock insufficient) {
            result = rejected(Status.FAILED_PRECONDITION.withDescription(
                    "Insufficient stock for " + insufficient.sku()
                            + ": available=" + insufficient.available()
                            + ", requested=" + insufficient.requested()));
        } else if (outcome instanceof InventoryMutationOutcome.InsufficientReservation insufficient) {
            result = rejected(Status.FAILED_PRECONDITION.withDescription(
                    "Insufficient reserved stock for " + insufficient.sku()
                            + ": reserved=" + insufficient.reserved()
                            + ", requested=" + insufficient.requested()));
        } else if (outcome instanceof InventoryMutationOutcome.VersionConflict conflict) {
            result = rejected(Status.ABORTED.withDescription(
                    "Version mismatch for " + conflict.sku()
                            + ": expected=" + conflict.expectedVersion()
                            + ", actual=" + conflict.actualVersion()));
        } else if (outcome instanceof InventoryMutationOutcome.ProductAlreadyExists exists) {
            result = rejected(Status.ALREADY_EXISTS.withDescription("Product already exists: " + exists.sku()));
        } else {
            final InventoryMutationOutcome.ProductNotFound missing =
                    (InventoryMutationOutcome.ProductNotFound) outcome;
            result = rejected(Status.NOT_FOUND.withDescription("Product not found: " + missing.sku()));
        }
        return result;
    }

    private static InventoryCommandResult rejected(final Status status) {
        return new InventoryCommandResult(status, null, false);
    }
}