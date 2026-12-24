package com.workshop.grpc.common.transport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies channel trust material and optional mutual-TLS identity invariants without opening a channel. */
class GrpcClientTlsSettingsTest {

    @TempDir
    private Path temporaryDirectory;

    @Test
    void acceptsServerTrustWithoutAnOptionalClientIdentity() throws IOException {
        final Path trust = Files.writeString(temporaryDirectory.resolve("trust.pem"), "trust");

        final GrpcClientTlsSettings settings =
                new GrpcClientTlsSettings(trust, Optional.empty(), Optional.empty(), false);

        assertEquals(trust.toAbsolutePath().normalize(), settings.trustCertificate());
        assertEquals(Optional.empty(), settings.certificateChain());
        assertEquals(Optional.empty(), settings.privateKey());
    }

    @Test
    void requiresReadableTrustAndACompleteIdentityForMutualTls() throws IOException {
        final Path trust = Files.writeString(temporaryDirectory.resolve("trust.pem"), "trust");
        final Path certificate = Files.writeString(temporaryDirectory.resolve("client.pem"), "certificate");
        final Path key = Files.writeString(temporaryDirectory.resolve("client.key"), "key");

        assertThrows(NullPointerException.class,
                () -> new GrpcClientTlsSettings(null, Optional.empty(), Optional.empty(), false));
        assertThrows(NullPointerException.class,
                () -> new GrpcClientTlsSettings(trust, null, Optional.empty(), false));
        assertThrows(IllegalArgumentException.class,
                () -> new GrpcClientTlsSettings(trust, Optional.empty(), Optional.empty(), true));
        assertThrows(IllegalArgumentException.class,
                () -> new GrpcClientTlsSettings(
                        trust, Optional.of(certificate), Optional.empty(), false));
        assertThrows(IllegalArgumentException.class,
                () -> new GrpcClientTlsSettings(
                        temporaryDirectory.resolve("missing-ca.pem"), Optional.empty(), Optional.empty(), false));
        assertThrows(IllegalArgumentException.class,
                () -> new GrpcClientTlsSettings(trust, Optional.of(temporaryDirectory), Optional.of(key), false));

        final GrpcClientTlsSettings settings =
                new GrpcClientTlsSettings(trust, Optional.of(certificate), Optional.of(key), true);
        assertEquals(Optional.of(certificate.toAbsolutePath().normalize()), settings.certificateChain());
        assertEquals(Optional.of(key.toAbsolutePath().normalize()), settings.privateKey());
    }
}