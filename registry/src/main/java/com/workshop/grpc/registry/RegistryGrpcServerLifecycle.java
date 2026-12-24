package com.workshop.grpc.registry;

import com.workshop.grpc.common.transport.GrpcTlsContexts;
import io.grpc.Server;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.netty.shaded.io.netty.channel.ChannelOption;
import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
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

    private final GrpcRegistryService registryService;
    private final EndpointCatalog catalog;
    private final int grpcPort;
    private final boolean tcpNoDelay;
    private final Duration heartbeatTimeout;
    private final long waitMillis;
    private final GrpcTlsContexts tlsContexts;
    private final AtomicBoolean running;
    private Server server;
    private ExecutorService virtualExecutor;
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
    @Autowired
    public RegistryGrpcServerLifecycle(
            final GrpcRegistryService registryService,
            final EndpointCatalog catalog,
            @Value("${grpc.server.port:9090}") final int grpcPort,
            @Value("${grpc.server.tcp-no-delay:true}") final boolean tcpNoDelay,
            @Value("${grpc.registry.heartbeat-timeout-ms:6000}") final long timeoutMs,
            @Value("${grpc.server.shutdown-wait-ms:5000}") final long waitMillis,
            final GrpcTlsContexts tlsContexts) {
        this.registryService = Objects.requireNonNull(registryService, "registryService must not be null");
        this.catalog = Objects.requireNonNull(catalog, "catalog must not be null");
        this.tlsContexts = Objects.requireNonNull(tlsContexts, "tlsContexts must not be null");
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException("timeoutMs must be positive");
        }
        if (waitMillis <= 0) {
            throw new IllegalArgumentException("waitMillis must be positive");
        }
        this.grpcPort = grpcPort;
        this.tcpNoDelay = tcpNoDelay;
        this.heartbeatTimeout = Duration.ofMillis(timeoutMs);
        this.waitMillis = waitMillis;
        this.running = new AtomicBoolean(false);
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            virtualExecutor = Executors.newVirtualThreadPerTaskExecutor();
            server = tlsContexts.configureServer(NettyServerBuilder.forPort(grpcPort))
                    .withChildOption(ChannelOption.TCP_NODELAY, tcpNoDelay)
                    .executor(virtualExecutor)
                    .addService(registryService)
                    .build()
                    .start();
            reaperScheduler = Executors.newSingleThreadScheduledExecutor(
                    Thread.ofVirtual().name("registry-reaper-", 0).factory());
            reaperScheduler.scheduleAtFixedRate(
                    () -> catalog.evictExpiredEndpoints(heartbeatTimeout),
                    heartbeatTimeout.toMillis(),
                    heartbeatTimeout.toMillis() / 2,
                    TimeUnit.MILLISECONDS);
            LOG.info("gRPC Discovery Registry started on port {} (TCP_NODELAY={})", grpcPort, tcpNoDelay);
        } catch (IOException | IllegalStateException | IllegalArgumentException ex) {
            running.set(false);
            if (reaperScheduler != null) {
                reaperScheduler.shutdownNow();
            }
            forceStartupCleanup();
            virtualExecutor.shutdownNow();
            throw new IllegalStateException("Failed to start gRPC Discovery Registry on port " + grpcPort, ex);
        }
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        reaperScheduler.shutdownNow();
        server.shutdown();
        try {
            if (!server.awaitTermination(waitMillis, TimeUnit.MILLISECONDS)) {
                forceTermination();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            forceTermination();
        }
        virtualExecutor.shutdownNow();
        LOG.info("gRPC Discovery Registry stopped");
    }

    private void forceTermination() {
        server.shutdownNow();
        boolean wasInterrupted = Thread.interrupted();
        try {
            server.awaitTermination(waitMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            wasInterrupted = true;
        }
        if (wasInterrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void forceStartupCleanup() {
        if (server != null) {
            server.shutdownNow();
            try {
                server.awaitTermination(waitMillis, TimeUnit.MILLISECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }
}
