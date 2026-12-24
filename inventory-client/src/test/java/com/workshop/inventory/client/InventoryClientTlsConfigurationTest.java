package com.workshop.inventory.client;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.workshop.grpc.common.transport.GrpcTlsContexts;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

/** Verifies client TLS profile property binding and context construction without opening network channels. */
class InventoryClientTlsConfigurationTest {

    @Test
    void buildsTheClientTlsContextWithoutOpeningPorts() {
        final Path certificate = tlsMaterial("test-certificate.pem");
        final Path privateKey = tlsMaterial("test-private-key.pem");
        try (AnnotationConfigApplicationContext tls = new AnnotationConfigApplicationContext()) {
            tls.getEnvironment().setActiveProfiles("tls");
            tls.getEnvironment().getPropertySources().addFirst(new MapPropertySource("tls-test", Map.of(
                    "grpc.tls.client.trust-certificate", certificate.toString(),
                    "grpc.tls.client.certificate-chain", certificate.toString(),
                    "grpc.tls.client.private-key", privateKey.toString(),
                    "grpc.tls.client.mutual-tls", "true")));
            tls.register(InventoryClientTlsConfiguration.class);
            tls.refresh();
            final GrpcTlsContexts contexts = tls.getBean(GrpcTlsContexts.class);
            assertTrue(contexts.serverSslContext().isEmpty());
            assertTrue(contexts.clientSslContext().isPresent());
        }
    }

    private Path tlsMaterial(final String fileName) {
        return Path.of(System.getProperty("user.dir"), "..", "common-grpc", "src", "test", "resources", "tls-material", fileName)
                .toAbsolutePath()
                .normalize();
    }
}