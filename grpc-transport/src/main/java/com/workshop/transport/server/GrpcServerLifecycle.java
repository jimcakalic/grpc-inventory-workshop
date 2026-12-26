package com.workshop.transport.server;

import com.workshop.transport.security.GrpcTlsContexts;
import io.grpc.BindableService;
import io.grpc.ServerInterceptor;
import io.grpc.Server;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.netty.shaded.io.netty.channel.ChannelOption;
import java.io.IOException;
import java.util.Objects;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Owns one explicit Netty gRPC server, its virtual-thread executor, and bounded shutdown ordering.
 *
 * <p>Applications retain their own lifecycle beans for domain-specific drain and registration ordering and delegate
 * the transport start/stop portion to this component. The component is thread-safe against duplicate Spring callbacks.</p>
 */
@SuppressWarnings({"PMD.DoNotUseThreads", "PMD.GuardLogStatement"})
public final class GrpcServerLifecycle implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(GrpcServerLifecycle.class);

    private final BindableService service;
    private final String serviceName;
    private final int port;
    private final boolean tcpNoDelay;
    private final long waitMillis;
    private final int phase;
    private final GrpcTlsContexts tlsContexts;
    private final List<ServerInterceptor> interceptors;
    private final AtomicBoolean running = new AtomicBoolean();
    private final ReentrantLock lifecycleLock = new ReentrantLock();
    private Server server;
    private ExecutorService executor;

    /**
     * Creates one reusable lifecycle-managed gRPC listener.
     *
     * @param service service bound to the listener
     * @param serviceName operational name used in lifecycle logs
     * @param port listener port
     * @param tcpNoDelay enables TCP_NODELAY for accepted sockets
     * @param waitMillis maximum wait for each server/executor shutdown stage
     * @param phase Spring lifecycle ordering phase
     * @param tlsContexts profile-selected TLS settings
     */
    public GrpcServerLifecycle(
            final BindableService service,
            final String serviceName,
            final int port,
            final boolean tcpNoDelay,
            final long waitMillis,
            final int phase,
            final GrpcTlsContexts tlsContexts) {
        this(service, serviceName, port, tcpNoDelay, waitMillis, phase, tlsContexts, List.of());
    }

    /**
     * Creates one lifecycle-managed listener with shared server interceptor plumbing.
     *
     * @param service service bound to the listener
     * @param serviceName operational name used in lifecycle logs
     * @param port listener port
     * @param tcpNoDelay enables TCP_NODELAY for accepted sockets
     * @param waitMillis maximum wait for each server/executor shutdown stage
     * @param phase Spring lifecycle ordering phase
     * @param tlsContexts profile-selected TLS settings
     * @param interceptors interceptors installed on the server
     */
    public GrpcServerLifecycle(
            final BindableService service,
            final String serviceName,
            final int port,
            final boolean tcpNoDelay,
            final long waitMillis,
            final int phase,
            final GrpcTlsContexts tlsContexts,
            final List<ServerInterceptor> interceptors) {
        this.service = Objects.requireNonNull(service, "service must not be null");
        if (serviceName == null || serviceName.isBlank()) {
            throw new IllegalArgumentException("serviceName must not be blank");
        }
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("port must be between 0 and 65535");
        }
        if (waitMillis <= 0) {
            throw new IllegalArgumentException("waitMillis must be positive");
        }
        this.serviceName = serviceName;
        this.port = port;
        this.tcpNoDelay = tcpNoDelay;
        this.waitMillis = waitMillis;
        this.phase = phase;
        this.tlsContexts = Objects.requireNonNull(tlsContexts, "tlsContexts must not be null");
        this.interceptors = List.copyOf(Objects.requireNonNull(interceptors, "interceptors must not be null"));
    }

    /** Starts the listener once using the application-owned virtual-thread executor. */
    @Override
    public void start() {
        lifecycleLock.lock();
        try {
            if (running.compareAndSet(false, true)) {
                executor = Executors.newVirtualThreadPerTaskExecutor();
                try {
                    final NettyServerBuilder builder = tlsContexts.configureServer(NettyServerBuilder.forPort(port))
                            .withChildOption(ChannelOption.TCP_NODELAY, tcpNoDelay)
                            .executor(executor)
                            .addService(service);
                    interceptors.forEach(builder::intercept);
                    server = builder.build().start();
                    LOG.info("{} gRPC server started on port {} (TCP_NODELAY={})", serviceName, port, tcpNoDelay);
                } catch (IOException | IllegalStateException | IllegalArgumentException exception) {
                    running.set(false);
                    executor.shutdownNow();
                    throw new IllegalStateException(
                            "Unable to start " + serviceName + " gRPC server on port " + port, exception);
                }
            }
        } finally {
            lifecycleLock.unlock();
        }
    }

    /** Stops the listener before terminating the executor that services its RPC callbacks. */
    @Override
    public void stop() {
        lifecycleLock.lock();
        try {
            if (running.compareAndSet(true, false)) {
                if (new GrpcServerShutdown(server, executor, waitMillis).stop()) {
                    Thread.currentThread().interrupt();
                }
                LOG.info("{} gRPC server stopped", serviceName);
            }
        } finally {
            lifecycleLock.unlock();
        }
    }

    /**
     * Completes the Spring lifecycle callback only after the bounded transport stop finishes.
     *
     * @param callback Spring lifecycle completion callback
     */
    @Override
    public void stop(final Runnable callback) {
        Objects.requireNonNull(callback, "callback must not be null");
        stop();
        callback.run();
    }

    /**
     * Reports whether this listener is running.
     *
     * @return true while the gRPC server is active
     */
    @Override
    public boolean isRunning() {
        return running.get();
    }

    /**
     * Starts this server automatically with the application context.
     *
     * @return true
     */
    @Override
    public boolean isAutoStartup() {
        return true;
    }

    /**
     * Returns the configured Spring lifecycle ordering phase.
     *
     * @return phase value
     */
    @Override
    public int getPhase() {
        return phase;
    }
}