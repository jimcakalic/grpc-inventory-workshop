package com.workshop.inventory.client;

import com.workshop.grpc.common.transport.GrpcClientTlsSettings;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * TLS trust and optional client identity bound only for the client's {@code tls} profile.
 *
 * @param client bindable trust material and optional mTLS certificate identity
 */
@ConfigurationProperties(prefix = "grpc.tls")
public record InventoryClientTlsProperties(Client client) {

    /**
     * Requires a complete TLS client configuration before channel creation.
     */
    public InventoryClientTlsProperties {
        Objects.requireNonNull(client, "client TLS settings must not be null");
    }

    /**
     * Bindable client trust and identity paths; conversion creates the validated shared transport memento.
     *
     * @param trustCertificate trust anchor for registry and shard peers
     * @param certificateChain optional client certificate chain
     * @param privateKey optional client private key
     * @param mutualTls whether peers require this channel to present a client identity
     */
    public record Client(Path trustCertificate, Path certificateChain, Path privateKey, boolean mutualTls) {

        /**
         * Enforces paired and required client identity paths before Spring creates channels.
         */
        public Client {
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