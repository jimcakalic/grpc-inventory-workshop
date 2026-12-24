package com.workshop.inventory.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Spring Boot application entry point for an {@code inventory-server} shard.
 *
 * <p>Wires the explicit gRPC server lifecycle, partitioned in-memory store, idempotency tracker,
 * and registry heartbeat client without third-party gRPC Spring Boot starters.
 */
@SpringBootApplication
@SuppressWarnings("PMD.UseUtilityClass")
public class InventoryServerApplication {

    /**
     * Creates the stateless server configuration bean; Spring owns the shard and registry lifecycles.
     */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public InventoryServerApplication() {
    }

    /**
     * Launches the inventory server application.
     *
     * @param args command-line arguments
     */
    public static void main(final String[] args) {
        SpringApplication.run(InventoryServerApplication.class, args);
    }
}
