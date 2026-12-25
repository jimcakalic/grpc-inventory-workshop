package com.workshop.transport.security;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.grpc.netty.shaded.io.netty.buffer.ByteBufAllocator;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import javax.net.ssl.SSLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies TLS 1.3 context construction and profile-selected Netty builder configuration. */
class GrpcTlsContextFactoryTest {

    @TempDir
    private Path temporaryDirectory;

    @Test
    void buildsTlsContextsAndConfiguresNettyBuilders() throws Exception {
        final Path certificate = Path.of(getClass().getResource("/tls-material/test-certificate.pem").toURI());
        final Path privateKey = Path.of(getClass().getResource("/tls-material/test-private-key.pem").toURI());
        final GrpcTlsContextFactory factory = new GrpcTlsContextFactory();
        final SslContext server = factory.serverContext(new GrpcServerTlsSettings(certificate, privateKey, certificate, true));
        final SslContext client = factory.clientContext(new GrpcClientTlsSettings(
                certificate, Optional.of(certificate), Optional.of(privateKey), true));
        assertNotNull(server.newEngine(ByteBufAllocator.DEFAULT));
        assertNotNull(client.newEngine(ByteBufAllocator.DEFAULT));
        assertNotNull(new GrpcTlsContexts(Optional.of(server), Optional.of(client))
                .configureServer(io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder.forPort(0)));
        assertNotNull(new GrpcTlsContexts(Optional.of(server), Optional.of(client))
                .configureClient(io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder.forAddress("localhost", 1234)));
        assertNotNull(factory.serverContext(new GrpcServerTlsSettings(certificate, privateKey, certificate, false)));
        assertNotNull(factory.clientContext(new GrpcClientTlsSettings(
                certificate, Optional.empty(), Optional.empty(), false)));
    }

    @Test
    void rejectsInvalidInputsAndMapsMalformedKeyToTlsError() throws Exception {
        final GrpcTlsContextFactory factory = new GrpcTlsContextFactory();
        assertThrows(NullPointerException.class, () -> factory.serverContext(null));
        assertThrows(NullPointerException.class, () -> factory.clientContext(null));
        final GrpcTlsContexts plaintext = new GrpcTlsContexts();
        assertThrows(NullPointerException.class, () -> plaintext.configureServer(null));
        assertThrows(NullPointerException.class, () -> plaintext.configureClient(null));
        final Path certificate = Path.of(getClass().getResource("/tls-material/test-certificate.pem").toURI());
        final Path invalidKey = Files.writeString(temporaryDirectory.resolve("invalid.pem"), "not a private key");
        assertThrows(SSLException.class, () -> factory.serverContext(
                new GrpcServerTlsSettings(certificate, invalidKey, certificate, false)));
        assertThrows(SSLException.class, () -> factory.clientContext(new GrpcClientTlsSettings(
                certificate, Optional.of(certificate), Optional.of(invalidKey), false)));
    }
}