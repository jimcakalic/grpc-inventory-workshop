package com.workshop.inventory.client;

import static org.mockito.Mockito.mockStatic;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.boot.SpringApplication;

/**
 * Verifies the inventory-client entry point delegates startup to Spring Boot.
 */
final class InventoryClientApplicationTest {

    @Test
    void forwardsCommandLineArgumentsToSpringApplication() {
        final String[] arguments = {"--spring.main.web-application-type=none"};
        try (MockedStatic<SpringApplication> springApplication = mockStatic(SpringApplication.class)) {
            InventoryClientApplication.main(arguments);
            springApplication.verify(() -> SpringApplication.run(InventoryClientApplication.class, arguments));
        }
    }
}