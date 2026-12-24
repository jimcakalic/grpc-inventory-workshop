package com.workshop.grpc.common.discovery;

import com.workshop.grpc.common.retry.JitteredExponentialBackoff;

import com.workshop.grpc.registry.proto.EndpointSnapshot;
import com.workshop.grpc.registry.proto.RegistryServiceGrpc;
import com.workshop.grpc.registry.proto.WatchRequest;
import io.grpc.ManagedChannel;
import io.grpc.NameResolver;
import io.grpc.Status;
import io.grpc.StatusOr;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import java.net.URI;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resolves an inventory service authority by watching the registry's server-push topology stream.
 *
 * <p>The resolver is safe for asynchronous gRPC callbacks; the shared registry channel and
 * scheduler remain owned by the Spring lifecycle that constructs its provider.</p>
 */
@SuppressWarnings("PMD.DoNotUseThreads")
public final class RegistryNameResolver extends NameResolver {

    private static final Logger LOG = LoggerFactory.getLogger(RegistryNameResolver.class);

    private final String registryService;
    private final ManagedChannel registryChannel;
    private final ScheduledExecutorService scheduler;
    private final EndpointAddressTranslator translator;
    private final JitteredExponentialBackoff backoff;
    private final AtomicBoolean started;
    private final AtomicBoolean terminated;
    private final AtomicLong watchGeneration;
    private final AtomicReference<Listener2> listener;
    private final AtomicReference<ClientCallStreamObserver<WatchRequest>> activeCall;
    private final AtomicBoolean reconnectPending;
    private final AtomicReference<ScheduledFuture<?>> reconnectTask;

    /**
     * Creates a resolver for one registry service name.
     *
     * @param serviceName non-blank registry service name
     * @param registryChannel shared channel to the registry service
     * @param scheduler shared scheduler used for stream reconnects
     */
    public RegistryNameResolver(
            final String serviceName,
            final ManagedChannel registryChannel,
            final ScheduledExecutorService scheduler) {
        this(serviceName, registryChannel, scheduler, new JitteredExponentialBackoff(
                Duration.ofSeconds(1),
                Duration.ofSeconds(30),
                0.2,
                8,
                () -> ThreadLocalRandom.current().nextDouble()));
    }

    /**
     * Creates a resolver with isolated jittered retry state.
     *
     * @param serviceName non-blank registry service name
     * @param registryChannel shared channel to the registry service
     * @param scheduler shared scheduler used for stream reconnects
     * @param backoff reconnect retry policy owned by this resolver
     */
    public RegistryNameResolver(
            final String serviceName,
            final ManagedChannel registryChannel,
            final ScheduledExecutorService scheduler,
            final JitteredExponentialBackoff backoff) {
        super();
        if (serviceName == null || serviceName.isBlank()) {
            throw new IllegalArgumentException("serviceName must not be blank");
        }
        this.registryService = serviceName;
        this.registryChannel = Objects.requireNonNull(registryChannel, "registryChannel must not be null");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
        this.backoff = Objects.requireNonNull(backoff, "backoff must not be null");
        this.translator = new EndpointAddressTranslator(InetSocketAddress::new);
        this.started = new AtomicBoolean();
        this.terminated = new AtomicBoolean();
        this.watchGeneration = new AtomicLong();
        this.listener = new AtomicReference<>();
        this.activeCall = new AtomicReference<>();
        this.reconnectPending = new AtomicBoolean();
        this.reconnectTask = new AtomicReference<>();
    }

    /**
     * Returns the logical authority used for service discovery.
     *
     * @return configured registry service name
     */
    @Override
    public String getServiceAuthority() {
        return registryService;
    }

    /**
     * Starts the registry watch exactly once for this resolver instance.
     *
     * @param resolverListener gRPC listener receiving address updates
     */
    @Override
    public void start(final Listener2 resolverListener) {
        Objects.requireNonNull(resolverListener, "listener must not be null");
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("Name resolver has already been started");
        }
        listener.set(resolverListener);
        openWatch();
    }

    /**
     * Stops future reconnect attempts; the registry channel remains externally owned.
     */
    @Override
    public void shutdown() {
        if (terminated.compareAndSet(false, true)) {
            watchGeneration.incrementAndGet();
            cancelReconnect();
            final ClientCallStreamObserver<WatchRequest> call = activeCall.getAndSet(null);
            if (call != null) {
                call.cancel("Name resolver shut down", null);
            }
        }
    }

    /**
     * Reopens the registry watch immediately when this resolver is active.
     */
    @Override
    public void refresh() {
        if (started.get() && !terminated.get()) {
            openWatch();
        }
    }

    private void openWatch() {
        if (terminated.get()) {
            return;
        }
        cancelReconnect();
        final long currentGeneration = watchGeneration.incrementAndGet();
        final ClientCallStreamObserver<WatchRequest> previousCall = activeCall.getAndSet(null);
        final ClientResponseObserver<WatchRequest, EndpointSnapshot> observer = new ClientResponseObserver<>() {
            @Override
            public void beforeStart(final ClientCallStreamObserver<WatchRequest> requestStream) {
                if (isCurrent(currentGeneration)) {
                    activeCall.set(requestStream);
                } else {
                    requestStream.cancel("Registry watch superseded", null);
                }
            }

            @Override
            public void onNext(final EndpointSnapshot snapshot) {
                if (isCurrent(currentGeneration)) {
                    backoff.reset();
                    listener.get().onResult(NameResolver.ResolutionResult.newBuilder()
                            .setAddresses(translator.translate(snapshot))
                            .build());
                }
            }

            @Override
            public void onError(final Throwable throwable) {
                reportErrorAndReconnect(Status.fromThrowable(throwable), currentGeneration);
            }

            @Override
            public void onCompleted() {
                reportErrorAndReconnect(
                        Status.UNAVAILABLE.withDescription("Registry watch stream completed"),
                        currentGeneration);
            }
        };
        if (previousCall != null) {
            previousCall.cancel("Refreshing registry watch", null);
        }
        RegistryServiceGrpc.newStub(registryChannel).watchEndpoints(
                WatchRequest.newBuilder().setServiceName(registryService).build(), observer);
    }

    private boolean isCurrent(final long generation) {
        return !terminated.get() && watchGeneration.get() == generation;
    }

    @SuppressWarnings("PMD.GuardLogStatement")
    private void reportErrorAndReconnect(final Status error, final long generation) {
        if (!isCurrent(generation) || !reconnectPending.compareAndSet(false, true)) {
            return;
        }
        LOG.warn("Registry watch interrupted for service '{}': {}", registryService, error.getDescription());
        activeCall.getAndSet(null);
        listener.get().onResult(NameResolver.ResolutionResult.newBuilder()
                    .setAddressesOrError(StatusOr.fromStatus(error))
                    .build());
        try {
            final ScheduledFuture<?> reconnect = scheduler.schedule(() -> {
                reconnectTask.set(null);
                reconnectPending.set(false);
                if (isCurrent(generation)) {
                    openWatch();
                }
            }, backoff.nextDelay().toNanos(), TimeUnit.NANOSECONDS);
            reconnectTask.set(reconnect);
        } catch (RejectedExecutionException exception) {
            reconnectPending.set(false);
            terminated.set(true);
        }
    }

    private void cancelReconnect() {
        reconnectPending.set(false);
        final ScheduledFuture<?> task = reconnectTask.getAndSet(null);
        if (task != null) {
            task.cancel(false);
        }
    }

    /**
     * Parses both authority-style and path-style {@code inventory} target URIs.
     *
     * @param target gRPC target URI
     * @return non-blank service name
     * @throws IllegalArgumentException if the URI has no service authority
     */
    public static String serviceName(final URI target) {
        Objects.requireNonNull(target, "target must not be null");
        final String authority = target.getAuthority();
        final String path = target.getPath();
        final String pathService = path == null ? null : path.replaceFirst("^/", "");
        final String targetService = authority != null && !authority.isBlank() ? authority : pathService;
        if (targetService == null || targetService.isBlank() || targetService.contains("/")) {
            throw new IllegalArgumentException("inventory target must include one service name");
        }
        return targetService;
    }
}