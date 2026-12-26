package com.workshop.inventory.server.config;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.workshop.transport.security.GrpcTlsContexts;
import java.nio.file.Path;
import java.util.Map;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

/** Verifies listener and registry-client TLS configuration, identity pairing, and profile activation without ports. */
class InventoryServerTlsConfigurationTest {

    @Test
    void buildsListenerAndRegistryClientTlsContextsWithoutOpeningPorts() {
        final Path certificate = tlsMaterial("test-certificate.pem");
        final Path privateKey = tlsMaterial("test-private-key.pem");
        try (AnnotationConfigApplicationContext tls = new AnnotationConfigApplicationContext()) {
            tls.registerBean(SimpleMeterRegistry.class);
            tls.getEnvironment().setActiveProfiles("tls");
            tls.getEnvironment().getPropertySources().addFirst(new MapPropertySource("tls-test", Map.of(
                    "grpc.tls.server.certificate-chain", certificate.toString(),
                    "grpc.tls.server.private-key", privateKey.toString(),
                    "grpc.tls.server.trust-certificate", certificate.toString(),
                    "grpc.tls.server.mutual-tls", "true",
                    "grpc.tls.registry-client.trust-certificate", certificate.toString(),
                    "grpc.tls.registry-client.certificate-chain", certificate.toString(),
                    "grpc.tls.registry-client.private-key", privateKey.toString(),
                    "grpc.tls.registry-client.mutual-tls", "true")));
            tls.register(InventoryServerGrpcTransportConfiguration.class, InventoryServerTlsConfiguration.class);
            tls.refresh();
            final GrpcTlsContexts contexts = tls.getBean(GrpcTlsContexts.class);
            assertTrue(contexts.serverSslContext().isPresent());
            assertTrue(contexts.clientSslContext().isPresent());
        }
    }

    @Test
    void enforcesRegistryClientCertificateAndKeyPairInConfigurationProperties() {
        final Path trust = tlsMaterial("test-certificate.pem");
        final Path certificate = tlsMaterial("test-certificate.pem");
        final Path privateKey = tlsMaterial("test-private-key.pem");

        assertThrows(IllegalArgumentException.class,
                () -> new InventoryServerTlsProperties.RegistryClient(trust, certificate, null, false));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryServerTlsProperties.RegistryClient(trust, null, privateKey, false));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryServerTlsProperties.RegistryClient(trust, null, null, true));

        assertNotNull(new InventoryServerTlsProperties.RegistryClient(trust, null, null, false));
        assertNotNull(new InventoryServerTlsProperties.RegistryClient(trust, certificate, privateKey, true));
    }

    private Path tlsMaterial(final String fileName) {
        return Path.of(System.getProperty("user.dir"), "..", "common-grpc", "src", "test", "resources", "tls-material", fileName)
                .toAbsolutePath()
                .normalize();
    }
}