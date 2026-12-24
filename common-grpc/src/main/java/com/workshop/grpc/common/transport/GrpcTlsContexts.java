package com.workshop.grpc.common.transport;

import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContext;
import java.util.Objects;
import java.util.Optional;

/**
 * Holds the server and channel TLS contexts selected by a Spring profile and applies them to Netty builders.
 *
 * @param serverSslContext optional server context; empty means plaintext server transport
 * @param clientSslContext optional client context; empty means plaintext channel transport
 */
public record GrpcTlsContexts(Optional<SslContext> serverSslContext, Optional<SslContext> clientSslContext) {

    /**
     * Creates the default plaintext transport selection.
     */
    public GrpcTlsContexts() {
        this(Optional.empty(), Optional.empty());
    }

    /**
     * Validates the profile-selected contexts before lifecycle startup.
     */
    public GrpcTlsContexts {
        Objects.requireNonNull(serverSslContext, "serverSslContext must not be null");
        Objects.requireNonNull(clientSslContext, "clientSslContext must not be null");
    }

    /**
     * Applies the configured server context, leaving a plaintext builder unchanged in local mode.
     *
     * @param builder Netty server builder
     * @return the configured builder
     */
    public NettyServerBuilder configureServer(final NettyServerBuilder builder) {
        Objects.requireNonNull(builder, "builder must not be null");
        return serverSslContext.map(builder::sslContext).orElse(builder);
    }

    /**
     * Applies the configured client context, leaving a plaintext builder unchanged in local mode.
     *
     * @param builder Netty channel builder
     * @return the configured builder
     */
    public NettyChannelBuilder configureClient(final NettyChannelBuilder builder) {
        Objects.requireNonNull(builder, "builder must not be null");
        return clientSslContext.map(builder::sslContext).orElseGet(builder::usePlaintext);
    }
}