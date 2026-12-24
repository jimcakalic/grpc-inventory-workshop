package com.workshop.inventory.server.config;

import com.workshop.grpc.common.transport.GrpcClientTlsSettings;
import com.workshop.grpc.common.transport.GrpcServerTlsSettings;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * TLS material for the inventory listener and its independent registry channel identity.
 *
 * @param server validated gRPC listener certificate and trust policy
 * @param registryClient validated trust and optional client identity for registry RPCs
 */
@ConfigurationProperties(prefix = "grpc.tls")
public record InventoryServerTlsProperties(GrpcServerTlsSettings server, RegistryClient registryClient) {

    /**
     * Requires TLS settings for both independently secured transport directions.
     */
    public InventoryServerTlsProperties {
        Objects.requireNonNull(server, "server TLS settings must not be null");
        Objects.requireNonNull(registryClient, "registry client TLS settings must not be null");
    }

    /**
     * Bindable trust and optional identity for the shard's channel to the registry.
     *
     * @param trustCertificate trust anchor used to authenticate the registry
     * @param certificateChain optional client certificate chain
     * @param privateKey optional client private key
     * @param mutualTls whether the registry requires this client channel to present a certificate
     */
    public record RegistryClient(Path trustCertificate, Path certificateChain, Path privateKey, boolean mutualTls) {

        /**
         * Enforces paired and required client identity paths before registry channel creation.
         */
        public RegistryClient {
            if ((certificateChain == null) != (privateKey == null)) {
                throw new IllegalArgumentException("client certificate and private key must be configured together");
            }
            if (mutualTls && certificateChain == null) {
                throw new IllegalArgumentException("mutual TLS requires a client certificate and private key");
            }
        }

        /**
         * Creates settings that additionally validate readable certificate and trust files.
         *
         * @return validated common gRPC client TLS settings
         */
        public GrpcClientTlsSettings transportSettings() {
            return new GrpcClientTlsSettings(
                    trustCertificate, Optional.ofNullable(certificateChain), Optional.ofNullable(privateKey), mutualTls);
        }
    }
}