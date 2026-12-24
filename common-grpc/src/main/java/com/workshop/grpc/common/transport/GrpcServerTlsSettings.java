package com.workshop.grpc.common.transport;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Immutable certificate material and peer-authentication policy for one gRPC server.
 *
 * @param certificateChain PEM server certificate chain
 * @param privateKey PEM private key corresponding to the server certificate
 * @param trustCertificate PEM trust anchor used to authenticate client certificates
 * @param mutualTls whether the server requires a client certificate
 */
public record GrpcServerTlsSettings(
        Path certificateChain, Path privateKey, Path trustCertificate, boolean mutualTls) {

    /**
     * Validates all material paths before a server lifecycle can bind a transport port.
     */
    public GrpcServerTlsSettings {
        certificateChain = requireReadableFile(certificateChain, "certificateChain");
        privateKey = requireReadableFile(privateKey, "privateKey");
        trustCertificate = requireReadableFile(trustCertificate, "trustCertificate");
    }

    private static Path requireReadableFile(final Path path, final String name) {
        Objects.requireNonNull(path, name + " must not be null");
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
            throw new IllegalArgumentException(name + " must be a readable regular file");
        }
        return path.toAbsolutePath().normalize();
    }
}