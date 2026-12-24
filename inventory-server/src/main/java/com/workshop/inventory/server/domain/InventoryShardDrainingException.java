package com.workshop.inventory.server.domain;

/**
 * Indicates that a mutation was rejected after the shard closed admission for application shutdown.
 */
public final class InventoryShardDrainingException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    /** Creates the standard fail-fast draining rejection. */
    public InventoryShardDrainingException() {
        super("Inventory shard is draining and no longer accepts mutations");
    }
}