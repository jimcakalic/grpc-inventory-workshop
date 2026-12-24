package com.workshop.inventory.server.config;

import com.workshop.grpc.common.transport.GrpcTlsContextFactory;
import com.workshop.grpc.common.transport.GrpcTlsContexts;
import java.util.Optional;
import javax.net.ssl.SSLException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Creates separate TLS 1.3 contexts for the inventory listener and registry client channel.
 */
@Configuration(proxyBeanMethods = false)
@Profile("tls")
@EnableConfigurationProperties(InventoryServerTlsProperties.class)
public class InventoryServerTlsConfiguration {

    /**
     * Creates the TLS profile configuration for inventory transport wiring.
     */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public InventoryServerTlsConfiguration() {
        super();
    }

    /**
     * Creates the stateless TLS context builder for inventory transport startup.
     *
     * @return context factory
     */
    @Bean
    public GrpcTlsContextFactory grpcTlsContextFactory() {
        return new GrpcTlsContextFactory();
    }

    /**
     * Builds both secure transport contexts before either gRPC lifecycle accepts traffic.
     *
     * @param properties validated inventory TLS settings
     * @param factory TLS context builder
     * @return independently configured listener and channel contexts
     * @throws SSLException if configured certificate material cannot be parsed
     */
    @Bean
    public GrpcTlsContexts grpcTlsContexts(
            final InventoryServerTlsProperties properties, final GrpcTlsContextFactory factory) throws SSLException {
        return new GrpcTlsContexts(
                Optional.of(factory.serverContext(properties.server())),
                Optional.of(factory.clientContext(properties.registryClient().transportSettings())));
    }
}