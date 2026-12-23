package com.workshop.inventory.server.domain;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class InventoryProductCommandTest {

    @Test
    void validatesProductAndReplenishmentCommandMementos() {
        new InventoryProductCommand.Create("create", "SKU", "Product", 0);
        new InventoryProductCommand.Replenish("SKU", 1);
        new InventoryProductCommand.ReplenishOnce("replenish", "SKU", 1);
        new InventoryProductCommand.Inspect("SKU");

        assertThrows(IllegalArgumentException.class,
                () -> new InventoryProductCommand.Create(null, "SKU", "Product", 0));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryProductCommand.Create(" ", "SKU", "Product", 0));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryProductCommand.Create("create", null, "Product", 0));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryProductCommand.Create("create", " ", "Product", 0));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryProductCommand.Create("create", "SKU", null, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryProductCommand.Create("create", "SKU", " ", 0));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryProductCommand.Create("create", "SKU", "Product", -1));
        assertThrows(IllegalArgumentException.class, () -> new InventoryProductCommand.Replenish(null, 1));
        assertThrows(IllegalArgumentException.class, () -> new InventoryProductCommand.Replenish(" ", 1));
        assertThrows(IllegalArgumentException.class, () -> new InventoryProductCommand.Replenish("SKU", 0));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryProductCommand.ReplenishOnce(null, "SKU", 1));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryProductCommand.ReplenishOnce(" ", "SKU", 1));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryProductCommand.ReplenishOnce("retry", null, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryProductCommand.ReplenishOnce("retry", " ", 1));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryProductCommand.ReplenishOnce("retry", "SKU", 0));
        assertThrows(IllegalArgumentException.class, () -> new InventoryProductCommand.Inspect(null));
        assertThrows(IllegalArgumentException.class, () -> new InventoryProductCommand.Inspect(" "));
    }
}