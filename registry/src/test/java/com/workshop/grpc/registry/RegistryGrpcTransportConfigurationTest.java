package com.workshop.grpc.registry;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.workshop.transport.security.GrpcTlsContexts;
import java.nio.file.Path;
import java.util.Map;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

/** Verifies registry profile selection and TLS context creation without starting the listener lifecycle. */
class RegistryGrpcTransportConfigurationTest {

    @Test
    void selectsPlaintextByDefaultAndBuildsTlsOnlyForTheTlsProfile() {
        try (AnnotationConfigApplicationContext plaintext = new AnnotationConfigApplicationContext()) {
            plaintext.registerBean(SimpleMeterRegistry.class);
            plaintext.register(RegistryGrpcTransportConfiguration.class);
            plaintext.refresh();
            assertTrue(plaintext.getBean(GrpcTlsContexts.class).serverSslContext().isEmpty());
            assertTrue(plaintext.getBean(GrpcTlsContexts.class).clientSslContext().isEmpty());
        }

        final Path certificate = tlsMaterial("test-certificate.pem");
        final Path privateKey = tlsMaterial("test-private-key.pem");
        try (AnnotationConfigApplicationContext tls = new AnnotationConfigApplicationContext()) {
            tls.registerBean(SimpleMeterRegistry.class);
            tls.getEnvironment().setActiveProfiles("tls");
            tls.getEnvironment().getPropertySources().addFirst(new MapPropertySource("tls-test", Map.of(
                    "grpc.tls.server.certificate-chain", certificate.toString(),
                    "grpc.tls.server.private-key", privateKey.toString(),
                    "grpc.tls.server.trust-certificate", certificate.toString(),
                    "grpc.tls.server.mutual-tls", "true")));
            tls.register(RegistryGrpcTransportConfiguration.class);
            tls.refresh();
            assertTrue(tls.getBean(GrpcTlsContexts.class).serverSslContext().isPresent());
            assertFalse(tls.getBean(GrpcTlsContexts.class).clientSslContext().isPresent());
        }
    }

    private Path tlsMaterial(final String fileName) {
        return Path.of(System.getProperty("user.dir"), "..", "common-grpc", "src", "test", "resources", "tls-material", fileName)
                .toAbsolutePath()
                .normalize();
    }
}