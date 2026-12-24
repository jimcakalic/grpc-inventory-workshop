package com.workshop.grpc.common.transport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies server certificate, key, and trust paths are rejected before gRPC listener startup. */
class GrpcServerTlsSettingsTest {

    @TempDir
    private Path temporaryDirectory;

    @Test
    void normalizesReadableServerMaterialPaths() throws IOException {
        final Path certificate = Files.writeString(temporaryDirectory.resolve("server.pem"), "certificate");
        final Path key = Files.writeString(temporaryDirectory.resolve("server.key"), "key");
        final Path trust = Files.writeString(temporaryDirectory.resolve("trust.pem"), "trust");

        final GrpcServerTlsSettings settings = new GrpcServerTlsSettings(certificate, key, trust, true);

        assertEquals(certificate.toAbsolutePath().normalize(), settings.certificateChain());
        assertEquals(key.toAbsolutePath().normalize(), settings.privateKey());
        assertEquals(trust.toAbsolutePath().normalize(), settings.trustCertificate());
    }

    @Test
    void rejectsMissingOrNonFileServerMaterial() throws IOException {
        final Path certificate = Files.writeString(temporaryDirectory.resolve("server.pem"), "certificate");
        final Path key = Files.writeString(temporaryDirectory.resolve("server.key"), "key");
        final Path trust = Files.writeString(temporaryDirectory.resolve("trust.pem"), "trust");

        assertThrows(NullPointerException.class, () -> new GrpcServerTlsSettings(null, key, trust, false));
        assertThrows(IllegalArgumentException.class,
                () -> new GrpcServerTlsSettings(temporaryDirectory.resolve("missing.pem"), key, trust, false));
        assertThrows(IllegalArgumentException.class,
                () -> new GrpcServerTlsSettings(certificate, temporaryDirectory, trust, false));
        assertThrows(IllegalArgumentException.class,
                () -> new GrpcServerTlsSettings(certificate, key, temporaryDirectory.resolve("missing-ca.pem"), true));
    }
}