package com.workshop.inventory.server;

import static org.mockito.Mockito.mockStatic;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.boot.SpringApplication;

/**
 * Verifies the inventory-server entry point delegates startup to Spring Boot.
 */
final class InventoryServerApplicationTest {

    @Test
    void forwardsCommandLineArgumentsToSpringApplication() {
        final String[] arguments = {"--spring.main.web-application-type=none"};
        try (MockedStatic<SpringApplication> springApplication = mockStatic(SpringApplication.class)) {
            InventoryServerApplication.main(arguments);
            springApplication.verify(() -> SpringApplication.run(InventoryServerApplication.class, arguments));
        }
    }
}