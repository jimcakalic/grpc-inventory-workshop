package com.workshop.grpc.common.transport;

import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.netty.handler.ssl.ClientAuth;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContext;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContextBuilder;
import java.io.IOException;
import java.util.Objects;
import javax.net.ssl.SSLException;

/**
 * Builds Netty SSL contexts with TLS 1.3 and the supplied peer trust policy.
 *
 * <p>Instances hold no mutable state and may be used concurrently during application startup.
 */
public final class GrpcTlsContextFactory {

    /**
     * Creates the stateless TLS context builder.
     */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public GrpcTlsContextFactory() {
        super();
    }

    /**
     * Creates a server context that uses TLS 1.3 and optionally requires client authentication.
     *
     * @param settings validated server certificate and trust material
     * @return configured server SSL context
     * @throws SSLException if the certificate or private key cannot be parsed
     */
    public SslContext serverContext(final GrpcServerTlsSettings settings) throws SSLException {
        Objects.requireNonNull(settings, "settings must not be null");
        try {
            final SslContextBuilder builder = GrpcSslContexts.forServer(
                            settings.certificateChain().toFile(), settings.privateKey().toFile())
                    .protocols("TLSv1.3")
                    .trustManager(settings.trustCertificate().toFile())
                    .clientAuth(settings.mutualTls() ? ClientAuth.REQUIRE : ClientAuth.NONE);
            return build(builder);
        } catch (IllegalArgumentException exception) {
            throw new SSLException("Unable to load gRPC server TLS material", exception);
        }
    }

    /**
     * Creates a client context that verifies the server and optionally presents a client identity.
     *
     * @param settings validated trust material and optional client certificate
     * @return configured client SSL context
     * @throws SSLException if certificate material cannot be parsed
     */
    public SslContext clientContext(final GrpcClientTlsSettings settings) throws SSLException {
        Objects.requireNonNull(settings, "settings must not be null");
        try {
            final SslContextBuilder builder = GrpcSslContexts.forClient()
                    .protocols("TLSv1.3")
                    .trustManager(settings.trustCertificate().toFile());
            if (settings.certificateChain().isPresent()) {
                builder.keyManager(
                        settings.certificateChain().orElseThrow().toFile(),
                        settings.privateKey().orElseThrow().toFile());
            }
            return build(builder);
        } catch (IllegalArgumentException exception) {
            throw new SSLException("Unable to load gRPC client TLS material", exception);
        }
    }

    private static SslContext build(final SslContextBuilder builder) throws SSLException {
        try {
            return builder.build();
        } catch (IOException | IllegalArgumentException exception) {
            throw new SSLException("Unable to load gRPC TLS material", exception);
        }
    }
}