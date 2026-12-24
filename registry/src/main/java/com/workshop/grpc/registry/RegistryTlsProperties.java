package com.workshop.grpc.registry;

import com.workshop.grpc.common.transport.GrpcServerTlsSettings;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Registry TLS material bound only when the {@code tls} Spring profile is active.
 *
 * @param server validated gRPC listener certificate and trust policy
 */
@ConfigurationProperties(prefix = "grpc.tls")
public record RegistryTlsProperties(GrpcServerTlsSettings server) {

    /**
     * Requires a complete server TLS configuration before the registry lifecycle can start.
     */
    public RegistryTlsProperties {
        Objects.requireNonNull(server, "server TLS settings must not be null");
    }
}