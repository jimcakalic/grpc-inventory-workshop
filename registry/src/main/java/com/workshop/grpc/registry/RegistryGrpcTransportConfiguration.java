package com.workshop.grpc.registry;

import com.workshop.transport.security.GrpcTlsContextFactory;
import com.workshop.transport.security.GrpcTlsContexts;
import com.workshop.transport.telemetry.GrpcTransportTelemetryConfiguration;
import java.util.Optional;
import javax.net.ssl.SSLException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.context.annotation.Import;

/**
 * Selects explicit plaintext or TLS gRPC listener configuration from the active Spring profile.
 */
@Configuration(proxyBeanMethods = false)
@Import(GrpcTransportTelemetryConfiguration.class)
public class RegistryGrpcTransportConfiguration {

    /**
     * Creates the stateless profile selector for registry transport configuration.
     */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public RegistryGrpcTransportConfiguration() {
    }

    /**
     * Selects the existing plaintext workshop behavior outside the TLS profile.
     *
     * @return plaintext transport selection
     */
    @Bean
    @Profile("!tls")
    public GrpcTlsContexts plaintextGrpcTlsContexts() {
        return new GrpcTlsContexts();
    }

    /** TLS-only property binding and validated server context creation. */
    @Configuration(proxyBeanMethods = false)
    @Profile("tls")
    @EnableConfigurationProperties(RegistryTlsProperties.class)
    public static class TlsProfile {

        /**
         * Creates the TLS-profile configuration container.
         */
        @SuppressWarnings("PMD.UnnecessaryConstructor")
        public TlsProfile() {
            super();
        }

        /**
         * Creates the reusable stateless TLS context builder.
         *
         * @return TLS context factory
         */
        @Bean
        public GrpcTlsContextFactory grpcTlsContextFactory() {
            return new GrpcTlsContextFactory();
        }

        /**
         * Builds the registry's TLS 1.3 listener context before the server lifecycle starts.
         *
         * @param properties validated registry TLS properties
         * @param factory TLS context builder
         * @return TLS-secured registry server selection
         * @throws SSLException if configured certificate material cannot be parsed
         */
        @Bean
        public GrpcTlsContexts grpcTlsContexts(
                final RegistryTlsProperties properties, final GrpcTlsContextFactory factory)
                throws SSLException {
            return new GrpcTlsContexts(Optional.of(factory.serverContext(properties.server())), Optional.empty());
        }
    }
}