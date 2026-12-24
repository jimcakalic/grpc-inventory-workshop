package com.workshop.inventory.client;

import com.workshop.grpc.common.transport.GrpcTlsContextFactory;
import com.workshop.grpc.common.transport.GrpcTlsContexts;
import java.util.Optional;
import javax.net.ssl.SSLException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Creates the TLS 1.3 context shared by the client's registry and shard-aware channels.
 */
@Configuration(proxyBeanMethods = false)
@Profile("tls")
@EnableConfigurationProperties(InventoryClientTlsProperties.class)
public class InventoryClientTlsConfiguration {

    /**
     * Creates the TLS profile configuration for client transport wiring.
     */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public InventoryClientTlsConfiguration() {
        super();
    }

    /**
     * Creates the stateless TLS context builder for client transport startup.
     *
     * @return context factory
     */
    @Bean
    public GrpcTlsContextFactory grpcTlsContextFactory() {
        return new GrpcTlsContextFactory();
    }

    /**
     * Builds the client TLS context before registry and inventory channels are created.
     *
     * @param properties validated client TLS settings
     * @param factory TLS context builder
     * @return secure client transport selection
     * @throws SSLException if configured certificate material cannot be parsed
     */
    @Bean
    public GrpcTlsContexts grpcTlsContexts(
            final InventoryClientTlsProperties properties, final GrpcTlsContextFactory factory) throws SSLException {
        return new GrpcTlsContexts(Optional.empty(), Optional.of(factory.clientContext(properties.client().transportSettings())));
    }
}