package com.workshop.inventory.client;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for the {@code inventory-client} gateway and workshop dashboard.
 */
@SpringBootApplication
@SuppressWarnings("PMD.UseUtilityClass")
public class InventoryClientApplication {

    /**
     * Creates the stateless gateway configuration bean; Spring owns the client transport lifecycle.
     */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public InventoryClientApplication() {
    }

    /**
     * Starts the inventory client gateway.
     *
     * @param args command-line arguments
     */
    public static void main(final String[] args) {
        SpringApplication.run(InventoryClientApplication.class, args);
    }
}
