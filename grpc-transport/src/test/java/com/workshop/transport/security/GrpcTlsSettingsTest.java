package com.workshop.transport.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Verifies TLS material path validation and mandatory client identity for mutual TLS. */
class GrpcTlsSettingsTest {

    private static final Path CERTIFICATE = Path.of("src", "test", "resources", "tls-material", "test-certificate.pem");
    private static final Path KEY = Path.of("src", "test", "resources", "tls-material", "test-private-key.pem");

    @Test
    void validatesReadableServerAndClientMaterial() {
        final GrpcServerTlsSettings server = new GrpcServerTlsSettings(CERTIFICATE, KEY, CERTIFICATE, true);
        final GrpcClientTlsSettings client = new GrpcClientTlsSettings(
                CERTIFICATE, Optional.of(CERTIFICATE), Optional.of(KEY), true);
        assertEquals(CERTIFICATE.toAbsolutePath().normalize(), server.certificateChain());
        assertEquals(KEY.toAbsolutePath().normalize(), client.privateKey().orElseThrow());
    }

    @Test
    void rejectsMissingPathsAndIncompleteMutualTlsIdentity() {
        assertThrows(NullPointerException.class, () -> new GrpcServerTlsSettings(null, KEY, CERTIFICATE, false));
        assertThrows(IllegalArgumentException.class,
                () -> new GrpcServerTlsSettings(Path.of("missing.pem"), KEY, CERTIFICATE, false));
        assertThrows(NullPointerException.class,
                () -> new GrpcClientTlsSettings(null, Optional.empty(), Optional.empty(), false));
        assertThrows(IllegalArgumentException.class,
                () -> new GrpcClientTlsSettings(CERTIFICATE, Optional.of(CERTIFICATE), Optional.empty(), false));
        assertThrows(IllegalArgumentException.class,
                () -> new GrpcClientTlsSettings(CERTIFICATE, Optional.empty(), Optional.of(KEY), false));
        assertThrows(NullPointerException.class,
                () -> new GrpcClientTlsSettings(CERTIFICATE, null, Optional.empty(), false));
        assertThrows(IllegalArgumentException.class,
                () -> new GrpcClientTlsSettings(CERTIFICATE, Optional.empty(), Optional.empty(), true));
        assertThrows(IllegalArgumentException.class,
                () -> new GrpcClientTlsSettings(Path.of("missing.pem"), Optional.empty(), Optional.empty(), false));
    }
}