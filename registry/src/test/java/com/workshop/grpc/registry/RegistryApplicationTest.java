package com.workshop.grpc.registry;

import static org.mockito.Mockito.mockStatic;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.boot.SpringApplication;

/**
 * Verifies the registry entry point delegates startup to Spring Boot.
 */
final class RegistryApplicationTest {

    @Test
    void forwardsCommandLineArgumentsToSpringApplication() {
        final String[] arguments = {"--spring.main.web-application-type=none"};
        try (MockedStatic<SpringApplication> springApplication = mockStatic(SpringApplication.class)) {
            RegistryApplication.main(arguments);
            springApplication.verify(() -> SpringApplication.run(RegistryApplication.class, arguments));
        }
    }
}