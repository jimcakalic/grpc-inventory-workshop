package com.workshop.grpc.registry;

import com.workshop.transport.security.GrpcTlsContexts;
import com.workshop.transport.server.GrpcServerLifecycle;
import com.workshop.transport.telemetry.GrpcServerTelemetryInterceptor;
import io.grpc.ServerInterceptor;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Explicit Spring {@link SmartLifecycle} manager for the Netty-backed gRPC discovery server
 * and periodic stale-endpoint sweep task.
 */
@Component
@SuppressWarnings("PMD.DoNotUseThreads")
public final class RegistryGrpcServerLifecycle implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(RegistryGrpcServerLifecycle.class);

    private final EndpointCatalog catalog;
    private final int grpcPort;
    private final boolean tcpNoDelay;
    private final Duration heartbeatTimeout;
    private final GrpcServerLifecycle transport;
    private final AtomicBoolean running;
    private ScheduledExecutorService reaperScheduler;

    /**
     * Constructs the gRPC server lifecycle component from externalized properties.
     *
     * @param registryService    gRPC service implementation
     * @param catalog            endpoint catalog
     * @param grpcPort           listening TCP port
     * @param tcpNoDelay         enables {@code TCP_NODELAY} on accepted sockets
     * @param timeoutMs heartbeat expiration threshold in milliseconds
     * @param waitMillis maximum graceful wait before forced shutdown
     */
    public RegistryGrpcServerLifecycle(
            final GrpcRegistryService registryService,
            final EndpointCatalog catalog,
            @Value("${grpc.server.port:9090}") final int grpcPort,
            @Value("${grpc.server.tcp-no-delay:true}") final boolean tcpNoDelay,
            @Value("${grpc.registry.heartbeat-timeout-ms:6000}") final long timeoutMs,
            @Value("${grpc.server.shutdown-wait-ms:5000}") final long waitMillis) {
        this(registryService, catalog, grpcPort, tcpNoDelay, timeoutMs, waitMillis, new GrpcTlsContexts());
    }

    /**
     * Constructs the Spring-managed registry lifecycle with its profile-selected transport security.
     *
     * @param registryService gRPC service implementation
     * @param catalog endpoint catalog
     * @param grpcPort listening TCP port
     * @param tcpNoDelay enables {@code TCP_NODELAY} on accepted sockets
     * @param timeoutMs heartbeat expiration threshold in milliseconds
     * @param waitMillis maximum graceful wait before forced shutdown
     * @param tlsContexts profile-selected server TLS settings
     */
    public RegistryGrpcServerLifecycle(
            final GrpcRegistryService registryService,
            final EndpointCatalog catalog,
            @Value("${grpc.server.port:9090}") final int grpcPort,
            @Value("${grpc.server.tcp-no-delay:true}") final boolean tcpNoDelay,
            @Value("${grpc.registry.heartbeat-timeout-ms:6000}") final long timeoutMs,
            @Value("${grpc.server.shutdown-wait-ms:5000}") final long waitMillis,
            final GrpcTlsContexts tlsContexts) {
        this(registryService, catalog, grpcPort, tcpNoDelay, timeoutMs, waitMillis, tlsContexts, List.of());
    }

    /**
     * Constructs the Spring-managed registry lifecycle with shared transport telemetry.
     *
     * @param registryService gRPC service implementation
     * @param catalog endpoint catalog
     * @param grpcPort listening TCP port
     * @param tcpNoDelay enables TCP_NODELAY on accepted sockets
     * @param timeoutMs heartbeat expiration threshold in milliseconds
     * @param waitMillis maximum graceful wait before forced shutdown
     * @param tlsContexts profile-selected server TLS settings
     * @param telemetry shared server telemetry interceptor
     */
    @Autowired
    public RegistryGrpcServerLifecycle(
            final GrpcRegistryService registryService,
            final EndpointCatalog catalog,
            @Value("${grpc.server.port:9090}") final int grpcPort,
            @Value("${grpc.server.tcp-no-delay:true}") final boolean tcpNoDelay,
            @Value("${grpc.registry.heartbeat-timeout-ms:6000}") final long timeoutMs,
            @Value("${grpc.server.shutdown-wait-ms:5000}") final long waitMillis,
            final GrpcTlsContexts tlsContexts,
            final GrpcServerTelemetryInterceptor telemetry) {
        this(registryService, catalog, grpcPort, tcpNoDelay, timeoutMs, waitMillis, tlsContexts,
                List.of(Objects.requireNonNull(telemetry, "telemetry must not be null")));
    }

    private RegistryGrpcServerLifecycle(
            final GrpcRegistryService registryService,
            final EndpointCatalog catalog,
            final int grpcPort,
            final boolean tcpNoDelay,
            final long timeoutMs,
            final long waitMillis,
            final GrpcTlsContexts tlsContexts,
            final List<ServerInterceptor> interceptors) {
        final GrpcRegistryService service = Objects.requireNonNull(registryService, "registryService must not be null");
        this.catalog = Objects.requireNonNull(catalog, "catalog must not be null");
        final GrpcTlsContexts tls = Objects.requireNonNull(tlsContexts, "tlsContexts must not be null");
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException("timeoutMs must be positive");
        }
        if (waitMillis <= 0) {
            throw new IllegalArgumentException("waitMillis must be positive");
        }
        this.grpcPort = grpcPort;
        this.tcpNoDelay = tcpNoDelay;
        this.heartbeatTimeout = Duration.ofMillis(timeoutMs);
        this.running = new AtomicBoolean(false);
        this.transport = new GrpcServerLifecycle(
                service, "Registry", grpcPort, tcpNoDelay, waitMillis, 0, tls, interceptors);
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            transport.start();
            reaperScheduler = Executors.newSingleThreadScheduledExecutor(
                    Thread.ofVirtual().name("registry-reaper-", 0).factory());
            reaperScheduler.scheduleAtFixedRate(
                    () -> catalog.evictExpiredEndpoints(heartbeatTimeout),
                    heartbeatTimeout.toMillis(),
                    heartbeatTimeout.toMillis() / 2,
                    TimeUnit.MILLISECONDS);
            LOG.info("gRPC Discovery Registry started on port {} (TCP_NODELAY={})", grpcPort, tcpNoDelay);
        } catch (IllegalStateException | IllegalArgumentException ex) {
            running.set(false);
            if (reaperScheduler != null) {
                reaperScheduler.shutdownNow();
            }
            transport.stop();
            throw new IllegalStateException("Failed to start gRPC Discovery Registry on port " + grpcPort, ex);
        }
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        reaperScheduler.shutdownNow();
        transport.stop();
        LOG.info("gRPC Discovery Registry stopped");
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }
}
