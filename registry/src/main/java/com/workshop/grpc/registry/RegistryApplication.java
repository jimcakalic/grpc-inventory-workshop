package com.workshop.grpc.registry;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for the standalone gRPC service discovery registry.
 */
@SpringBootApplication
@SuppressWarnings("PMD.UseUtilityClass")
public class RegistryApplication {

    /**
     * Creates the stateless registry configuration bean; Spring owns the registry and server lifecycle.
     */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public RegistryApplication() {
    }

    /**
     * Launches the discovery registry Spring Boot application.
     *
     * @param args command-line arguments
     */
    public static void main(final String[] args) {
        SpringApplication.run(RegistryApplication.class, args);
    }
}
