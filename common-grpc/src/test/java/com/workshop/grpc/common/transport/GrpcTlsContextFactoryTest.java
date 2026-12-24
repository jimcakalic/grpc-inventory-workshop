package com.workshop.grpc.common.transport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.netty.shaded.io.netty.buffer.ByteBufAllocator;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import javax.net.ssl.SSLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies TLS 1.3 context construction, plaintext selection, and malformed-material startup failures. */
class GrpcTlsContextFactoryTest {

    @TempDir
    private Path temporaryDirectory;

    @Test
    void buildsIndependentTls13ServerAndClientContexts() throws Exception {
        final Path certificate = certificatePath();
        final Path privateKey = privateKeyPath();
        final GrpcServerTlsSettings serverSettings = new GrpcServerTlsSettings(
                certificate, privateKey, certificate, true);
        final GrpcClientTlsSettings clientSettings = new GrpcClientTlsSettings(
                certificate, Optional.of(certificate), Optional.of(privateKey), true);
        final GrpcTlsContextFactory factory = new GrpcTlsContextFactory();

        final SslContext serverContext = factory.serverContext(serverSettings);
        final SslContext clientContext = factory.clientContext(clientSettings);

        assertNotNull(serverContext);
        assertNotNull(clientContext);
        assertTrue(serverContext.isServer());
        assertTrue(clientContext.isClient());
        final String[] serverProtocols = serverContext.newEngine(ByteBufAllocator.DEFAULT).getEnabledProtocols();
        final String[] clientProtocols = clientContext.newEngine(ByteBufAllocator.DEFAULT).getEnabledProtocols();
        assertEquals(List.of("TLSv1.3"), tlsVersions(serverProtocols));
        assertEquals(List.of("TLSv1.3"), tlsVersions(clientProtocols));
        final GrpcTlsContexts contexts = new GrpcTlsContexts(Optional.of(serverContext), Optional.of(clientContext));
        assertNotNull(contexts.configureServer(NettyServerBuilder.forPort(0)));
        assertNotNull(contexts.configureClient(NettyChannelBuilder.forAddress("localhost", 0)));
        assertNotNull(factory.serverContext(new GrpcServerTlsSettings(
                certificate, privateKey, certificate, false)));
        assertNotNull(factory.clientContext(new GrpcClientTlsSettings(
                certificate, Optional.empty(), Optional.empty(), false)));
    }

    @Test
    void rejectsMissingSettingsAndNullTransportBuilders() {
        final GrpcTlsContextFactory factory = new GrpcTlsContextFactory();
        assertThrows(NullPointerException.class, () -> factory.serverContext(null));
        assertThrows(NullPointerException.class, () -> factory.clientContext(null));
        final GrpcTlsContexts plaintext = new GrpcTlsContexts();
        assertThrows(NullPointerException.class, () -> plaintext.configureServer(null));
        assertThrows(NullPointerException.class, () -> plaintext.configureClient(null));
    }

    @Test
    void mapsInvalidPemContentsToTlsStartupFailure() throws Exception {
        final Path invalidKey = Files.writeString(temporaryDirectory.resolve("invalid-key.pem"), "not a private key");
        final Path certificate = certificatePath();
        final GrpcServerTlsSettings settings = new GrpcServerTlsSettings(certificate, invalidKey, certificate, false);
        assertThrows(SSLException.class, () -> new GrpcTlsContextFactory().serverContext(settings));
    }

    private Path certificatePath() throws Exception {
        return Path.of(GrpcTlsContextFactoryTest.class.getResource("/tls-material/test-certificate.pem").toURI());
    }

    private Path privateKeyPath() throws Exception {
        return Path.of(GrpcTlsContextFactoryTest.class.getResource("/tls-material/test-private-key.pem").toURI());
    }

    private List<String> tlsVersions(final String[] enabledProtocols) {
        return Arrays.stream(enabledProtocols).filter(protocol -> protocol.startsWith("TLSv")).toList();
    }
}