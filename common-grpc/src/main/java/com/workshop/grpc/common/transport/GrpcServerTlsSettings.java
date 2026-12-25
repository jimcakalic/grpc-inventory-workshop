package com.workshop.grpc.common.transport;

import java.nio.file.Path;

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
        final com.workshop.transport.security.GrpcServerTlsSettings validated =
                new com.workshop.transport.security.GrpcServerTlsSettings(
                        certificateChain, privateKey, trustCertificate, mutualTls);
        certificateChain = validated.certificateChain();
        privateKey = validated.privateKey();
        trustCertificate = validated.trustCertificate();
    }
}