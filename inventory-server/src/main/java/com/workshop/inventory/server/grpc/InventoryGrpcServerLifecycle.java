package com.workshop.inventory.server.grpc;

import com.workshop.inventory.server.domain.InventoryMutationAdmission;
import com.workshop.transport.security.GrpcTlsContexts;
import com.workshop.transport.server.GrpcServerLifecycle;
import com.workshop.transport.telemetry.GrpcServerTelemetryInterceptor;
import io.grpc.ServerInterceptor;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Owns the explicit Netty gRPC server, virtual-thread executor, and graceful application shutdown.
 */
@SuppressWarnings({"PMD.DoNotUseThreads", "PMD.GuardLogStatement"})
@Component
public final class InventoryGrpcServerLifecycle implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(InventoryGrpcServerLifecycle.class);
    private static final String PORT_PROPERTY = "${grpc.server.port:9091}";
    private static final String TCP_PROPERTY = "${grpc.server.tcp-no-delay:true}";
    private static final String WAIT_PROPERTY = "${grpc.server.shutdown-wait-ms:5000}";

    private final int port;
    private final boolean tcpNoDelay;
    private final InventoryMutationAdmission mutationAdmission;
    private final GrpcServerLifecycle transport;
    private final AtomicBoolean running;

    /**
     * Creates a server lifecycle configured for one inventory shard.
     *
     * @param service generated service adapter
     * @param port gRPC listening port
     * @param tcpNoDelay enables low-latency accepted sockets
     * @param waitMillis maximum graceful wait before forced transport shutdown
     */
    public InventoryGrpcServerLifecycle(
            final InventoryGrpcService service,
            @Value(PORT_PROPERTY) final int port,
            @Value(TCP_PROPERTY) final boolean tcpNoDelay,
            @Value(WAIT_PROPERTY) final long waitMillis) {
        this(service, port, tcpNoDelay, waitMillis, new InventoryMutationAdmission(), new GrpcTlsContexts());
    }

    /**
     * Creates the server lifecycle with the shard-wide mutation admission gate.
     *
     * @param service generated service adapter
     * @param port gRPC listening port
     * @param tcpNoDelay enables low-latency accepted sockets
     * @param waitMillis maximum graceful wait before forced transport shutdown
     * @param mutationAdmission admission gate closed before transport termination
     */
    public InventoryGrpcServerLifecycle(
            final InventoryGrpcService service,
            @Value(PORT_PROPERTY) final int port,
            @Value(TCP_PROPERTY) final boolean tcpNoDelay,
            @Value(WAIT_PROPERTY) final long waitMillis,
            final InventoryMutationAdmission mutationAdmission) {
        this(service, port, tcpNoDelay, waitMillis, mutationAdmission, new GrpcTlsContexts());
    }

    /**
     * Creates the Spring-managed shard server with lifecycle-owned transport security.
     *
     * @param service generated service adapter
     * @param port gRPC listening port
     * @param tcpNoDelay enables low-latency accepted sockets
     * @param waitMillis maximum graceful wait before forced transport shutdown
     * @param mutationAdmission admission gate closed before transport termination
     * @param tlsContexts profile-selected server TLS settings
     */
    public InventoryGrpcServerLifecycle(
            final InventoryGrpcService service,
            @Value(PORT_PROPERTY) final int port,
            @Value(TCP_PROPERTY) final boolean tcpNoDelay,
            @Value(WAIT_PROPERTY) final long waitMillis,
            final InventoryMutationAdmission mutationAdmission,
            final GrpcTlsContexts tlsContexts) {
        this(service, port, tcpNoDelay, waitMillis, mutationAdmission, tlsContexts, List.of());
    }

    /**
     * Creates the Spring-managed shard server with shared transport telemetry and lifecycle-owned security.
     *
     * @param service generated service adapter
     * @param port gRPC listening port
     * @param tcpNoDelay enables low-latency accepted sockets
     * @param waitMillis maximum graceful wait before forced transport shutdown
     * @param mutationAdmission admission gate closed before transport termination
     * @param tlsContexts profile-selected server TLS settings
     * @param telemetry shared server telemetry interceptor
     */
    @Autowired
    public InventoryGrpcServerLifecycle(
            final InventoryGrpcService service,
            @Value(PORT_PROPERTY) final int port,
            @Value(TCP_PROPERTY) final boolean tcpNoDelay,
            @Value(WAIT_PROPERTY) final long waitMillis,
            final InventoryMutationAdmission mutationAdmission,
            final GrpcTlsContexts tlsContexts,
            final GrpcServerTelemetryInterceptor telemetry) {
        this(service, port, tcpNoDelay, waitMillis, mutationAdmission, tlsContexts,
                List.of(Objects.requireNonNull(telemetry, "telemetry must not be null")));
    }

    private InventoryGrpcServerLifecycle(
            final InventoryGrpcService service,
            final int port,
            final boolean tcpNoDelay,
            final long waitMillis,
            final InventoryMutationAdmission mutationAdmission,
            final GrpcTlsContexts tlsContexts,
            final List<ServerInterceptor> interceptors) {
        final InventoryGrpcService inventoryService = Objects.requireNonNull(service, "service must not be null");
        this.mutationAdmission = Objects.requireNonNull(mutationAdmission, "mutationAdmission must not be null");
        final GrpcTlsContexts tls = Objects.requireNonNull(tlsContexts, "tlsContexts must not be null");
        if (port <= 0 || port > 65_535) {
            throw new IllegalArgumentException("port must be between 1 and 65535");
        }
        if (waitMillis <= 0) {
            throw new IllegalArgumentException("waitMillis must be positive");
        }
        this.port = port;
        this.tcpNoDelay = tcpNoDelay;
        this.running = new AtomicBoolean();
        this.transport = new GrpcServerLifecycle(
                inventoryService, "Inventory", port, tcpNoDelay, waitMillis, 0, tls, interceptors);
    }

    /**
     * Starts the Netty server with virtual-thread request execution and TCP_NODELAY.
     */
    @Override
    public void start() {
        if (running.compareAndSet(false, true)) {
            try {
                transport.start();
                LOG.info("Inventory gRPC server started on port {} (TCP_NODELAY={})", port, tcpNoDelay);
            } catch (IllegalStateException | IllegalArgumentException exception) {
                running.set(false);
                throw new IllegalStateException("Unable to start inventory gRPC server on port " + port, exception);
            }
        }
    }

    /**
     * Stops the gRPC server gracefully and then closes its virtual-thread executor.
     */
    @Override
    public void stop() {
        if (running.getAndSet(false)) {
            mutationAdmission.beginDrain();
            transport.stop();
            LOG.info("Inventory gRPC server stopped");
        }
    }

    /**
     * Stops the server before signaling Spring that shutdown is complete.
     *
     * @param callback Spring lifecycle completion callback
     */
    @Override
    public void stop(final Runnable callback) {
        stop();
        callback.run();
    }

    /**
     * Reports whether the gRPC server is active.
     *
     * @return true while accepting requests
     */
    @Override
    public boolean isRunning() {
        return running.get();
    }

    /**
     * Starts the gRPC server automatically with the application context.
     *
     * @return true
     */
    @Override
    public boolean isAutoStartup() {
        return true;
    }

    /**
     * Starts the gRPC server before the registry registration lifecycle.
     *
     * @return lifecycle phase value
     */
    @Override
    public int getPhase() {
        return 0;
    }

}