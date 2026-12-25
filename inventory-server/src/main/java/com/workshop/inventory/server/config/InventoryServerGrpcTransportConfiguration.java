package com.workshop.inventory.server.config;

import com.workshop.transport.client.NettyGrpcChannelFactory;
import com.workshop.transport.security.GrpcTlsContexts;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Selects plaintext gRPC transport for inventory servers outside the explicit TLS profile.
 */
@Configuration(proxyBeanMethods = false)
public class InventoryServerGrpcTransportConfiguration {

    /**
     * Creates the stateless plaintext transport configuration.
     */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public InventoryServerGrpcTransportConfiguration() {
        super();
    }

    /**
     * Keeps the local workshop transport plaintext unless {@code tls} is explicitly activated.
     *
     * @return plaintext transport selection
     */
    @Bean
    @Profile("!tls")
    public GrpcTlsContexts plaintextGrpcTlsContexts() {
        return new GrpcTlsContexts();
    }

    /**
     * Creates the shared explicit Netty channel builder for registry transport.
     *
     * @param tlsContexts profile-selected TLS settings
     * @return reusable channel factory
     */
    @Bean
    public NettyGrpcChannelFactory nettyGrpcChannelFactory(final GrpcTlsContexts tlsContexts) {
        return new NettyGrpcChannelFactory(tlsContexts);
    }
}