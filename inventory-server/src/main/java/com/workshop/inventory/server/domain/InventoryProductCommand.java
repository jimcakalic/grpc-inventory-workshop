package com.workshop.inventory.server.domain;

/**
 * Validated command mementos for product creation, replenishment, and inspection operations.
 */
public sealed interface InventoryProductCommand
        permits InventoryProductCommand.Create,
                InventoryProductCommand.Replenish,
                InventoryProductCommand.ReplenishOnce,
                InventoryProductCommand.Inspect {

    /**
     * Product creation command crossing the gRPC-to-domain boundary.
     *
     * @param idempotencyKey caller retry key
     * @param sku product identifier
     * @param name display name
     * @param initialQuantity non-negative opening balance
     */
    record Create(String idempotencyKey, String sku, String name, int initialQuantity)
            implements InventoryProductCommand {
        /** Validates create command fields. */
        public Create {
            requireText(idempotencyKey, "idempotencyKey");
            requireText(sku, skuFieldName());
            requireText(name, "name");
            if (initialQuantity < 0) {
                throw new IllegalArgumentException("initialQuantity must be non-negative");
            }
        }
    }

    /**
     * Replenishment command without a caller retry key.
     *
     * @param sku product identifier
     * @param quantity positive unit count
     */
    record Replenish(String sku, int quantity) implements InventoryProductCommand {
        /** Validates replenishment fields. */
        public Replenish {
            requireText(sku, skuFieldName());
            if (quantity <= 0) {
                throw new IllegalArgumentException("quantity must be positive");
            }
        }
    }

    /**
     * Idempotent replenishment command used by streamed RPC batches.
     *
     * @param idempotencyKey caller retry key
     * @param sku product identifier
     * @param quantity positive unit count
     */
    record ReplenishOnce(String idempotencyKey, String sku, int quantity) implements InventoryProductCommand {
        /** Validates idempotent replenishment fields. */
        public ReplenishOnce {
            requireText(idempotencyKey, "idempotencyKey");
            requireText(sku, skuFieldName());
            if (quantity <= 0) {
                throw new IllegalArgumentException("quantity must be positive");
            }
        }
    }

    /**
     * Inspection command for an individual product.
     *
     * @param sku product identifier
     */
    record Inspect(String sku) implements InventoryProductCommand {
        /** Validates the inspection key. */
        public Inspect {
            requireText(sku, skuFieldName());
        }
    }

    private static void requireText(final String value, final String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
    }

    private static String skuFieldName() {
        return "sku";
    }
}