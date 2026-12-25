package com.workshop.grpc.common.transport;

import io.grpc.netty.shaded.io.netty.handler.ssl.SslContext;
import java.util.Objects;
import javax.net.ssl.SSLException;

/**
 * Builds Netty SSL contexts with TLS 1.3 and the supplied peer trust policy.
 *
 * <p>Instances hold no mutable state and may be used concurrently during application startup.
 */
public final class GrpcTlsContextFactory {

    private final com.workshop.transport.security.GrpcTlsContextFactory delegate;

    /**
     * Creates the stateless TLS context builder.
     */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public GrpcTlsContextFactory() {
        super();
        this.delegate = new com.workshop.transport.security.GrpcTlsContextFactory();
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
        return delegate.serverContext(new com.workshop.transport.security.GrpcServerTlsSettings(
                settings.certificateChain(), settings.privateKey(), settings.trustCertificate(), settings.mutualTls()));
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
        return delegate.clientContext(new com.workshop.transport.security.GrpcClientTlsSettings(
                settings.trustCertificate(), settings.certificateChain(), settings.privateKey(), settings.mutualTls()));
    }
}