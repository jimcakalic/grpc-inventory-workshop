package com.workshop.grpc.common.transport;

import java.nio.file.Path;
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
        final com.workshop.transport.security.GrpcClientTlsSettings validated =
                new com.workshop.transport.security.GrpcClientTlsSettings(
                        trustCertificate, certificateChain, privateKey, mutualTls);
        trustCertificate = validated.trustCertificate();
        certificateChain = validated.certificateChain();
        privateKey = validated.privateKey();
    }
}