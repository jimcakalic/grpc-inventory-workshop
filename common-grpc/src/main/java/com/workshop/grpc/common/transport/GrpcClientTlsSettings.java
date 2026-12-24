package com.workshop.grpc.common.transport;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable trust and optional client-identity material for one gRPC channel.
 *
 * @param trustCertificate PEM trust anchor used to authenticate the server
 * @param certificateChain optional PEM client certificate chain
 * @param privateKey optional PEM private key corresponding to the client certificate
 * @param mutualTls whether the peer requires this channel to present a client certificate
 */
public record GrpcClientTlsSettings(
        Path trustCertificate,
        Optional<Path> certificateChain,
        Optional<Path> privateKey,
        boolean mutualTls) {

    /**
     * Validates trust material and enforces a complete client identity when mutual TLS is enabled.
     */
    public GrpcClientTlsSettings {
        trustCertificate = requireReadableFile(trustCertificate, "trustCertificate");
        Objects.requireNonNull(certificateChain, "certificateChain must not be null");
        Objects.requireNonNull(privateKey, "privateKey must not be null");
        if (certificateChain.isPresent() != privateKey.isPresent()) {
            throw new IllegalArgumentException("client certificate and private key must be configured together");
        }
        if (mutualTls && certificateChain.isEmpty()) {
            throw new IllegalArgumentException("mutual TLS requires a client certificate and private key");
        }
        certificateChain = certificateChain.map(path -> requireReadableFile(path, "certificateChain"));
        privateKey = privateKey.map(path -> requireReadableFile(path, "privateKey"));
    }

    private static Path requireReadableFile(final Path path, final String name) {
        Objects.requireNonNull(path, name + " must not be null");
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
            throw new IllegalArgumentException(name + " must be a readable regular file");
        }
        return path.toAbsolutePath().normalize();
    }
}