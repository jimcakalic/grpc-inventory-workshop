package com.workshop.inventory.server.grpc;

import com.workshop.grpc.inventory.proto.ProductRecord;
import io.grpc.Status;
import java.util.Objects;

/**
 * Validated adapter result pairing a gRPC status with an optional product memento.
 *
 * @param status gRPC operation status
 * @param product updated product on success, null on rejection
 * @param deduplicated whether this response replays an earlier successful command
 */
public record InventoryCommandResult(Status status, ProductRecord product, boolean deduplicated) {

    /** Validates status/product consistency at the domain-to-transport boundary. */
    public InventoryCommandResult {
        Objects.requireNonNull(status, "status must not be null");
        if (status.isOk() && product == null) {
            throw new IllegalArgumentException("successful command result requires a product");
        }
        if (!status.isOk() && product != null) {
            throw new IllegalArgumentException("rejected command result must not include a product");
        }
        if (deduplicated && !status.isOk()) {
            throw new IllegalArgumentException("rejected command result cannot be deduplicated");
        }
    }
}