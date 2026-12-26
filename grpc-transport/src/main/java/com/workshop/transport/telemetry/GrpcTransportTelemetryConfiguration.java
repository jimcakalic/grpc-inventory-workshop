package com.workshop.transport.telemetry;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides one shared set of transport telemetry collaborators for explicitly wired Spring applications.
 */
@Configuration(proxyBeanMethods = false)
public class GrpcTransportTelemetryConfiguration {

    /** Creates the stateless bean factory for transport telemetry. */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public GrpcTransportTelemetryConfiguration() {
    }

    /**
     * Creates the safe metadata and fallback context factory.
     *
     * @return thread-safe correlation context factory
     */
    @Bean
    public TelemetryContextFactory telemetryContextFactory() {
        return new TelemetryContextFactory();
    }

    /**
     * Registers shared transport meters in the application registry.
     *
     * @param registry Spring-managed Micrometer registry
     * @return transport SLI recorder
     */
    @Bean
    public GrpcTransportMetrics grpcTransportMetrics(final MeterRegistry registry) {
        return new GrpcTransportMetrics(registry, MethodTagLimiter.DEFAULT_LIMIT);
    }

    /**
     * Creates the shared outbound interceptor.
     *
     * @param contextFactory safe correlation context factory
     * @param metrics transport SLI recorder
     * @return client interceptor bean
     */
    @Bean
    public GrpcClientTelemetryInterceptor grpcClientTelemetryInterceptor(
            final TelemetryContextFactory contextFactory, final GrpcTransportMetrics metrics) {
        return new GrpcClientTelemetryInterceptor(contextFactory, metrics);
    }

    /**
     * Creates the shared inbound interceptor.
     *
     * @param contextFactory safe correlation context factory
     * @param metrics transport SLI recorder
     * @return server interceptor bean
     */
    @Bean
    public GrpcServerTelemetryInterceptor grpcServerTelemetryInterceptor(
            final TelemetryContextFactory contextFactory, final GrpcTransportMetrics metrics) {
        return new GrpcServerTelemetryInterceptor(contextFactory, metrics);
    }
}