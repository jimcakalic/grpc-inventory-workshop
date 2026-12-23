package com.workshop.inventory.client;

import com.workshop.grpc.common.routing.RoutingHeaders;
import com.workshop.grpc.inventory.proto.InventoryServiceGrpc;
import com.workshop.grpc.inventory.proto.StreamFrame;
import com.workshop.inventory.client.multiplex.CorrelatedFrame;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import java.util.Objects;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Owns one shard-affine bidirectional stream, with its routing metadata and reconnect behavior.
 */
@SuppressWarnings("PMD.DoNotUseThreads")
public final class InventoryClientShardSession {

    private final InventoryServiceGrpc.InventoryServiceStub stub;
    private final ScheduledExecutorService scheduler;
    private final long reconnectDelay;
    private final Consumer<CorrelatedFrame> inboundFrame;
    private final Consumer<Throwable> sessionFailure;
    private final AtomicBoolean running;
    private final AtomicBoolean reconnectPending;
    private final AtomicLong generation;
    private final AtomicReference<ClientCallStreamObserver<StreamFrame>> activeCall;

    /**
     * Creates a gRPC stream pinned to one registry instance through shard-picker metadata.
     *
     * @param channel shared inventory channel with registry resolver and shard-aware policy
     * @param scheduler externally managed reconnect scheduler
     * @param instanceId exact registry instance target for this stream
     * @param reconnectDelay delay before reopening an interrupted stream
     * @param inboundFrame response-frame callback
     * @param sessionFailure failure callback scoped to this shard
     */
    public InventoryClientShardSession(
            final ManagedChannel channel,
            final ScheduledExecutorService scheduler,
            final String instanceId,
            final long reconnectDelay,
            final Consumer<CorrelatedFrame> inboundFrame,
            final Consumer<Throwable> sessionFailure) {
        Objects.requireNonNull(channel, "channel must not be null");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
        if (instanceId == null || instanceId.isBlank()) {
            throw new IllegalArgumentException("instanceId must not be blank");
        }
        if (reconnectDelay <= 0) {
            throw new IllegalArgumentException("reconnectDelay must be positive");
        }
        this.reconnectDelay = reconnectDelay;
        this.inboundFrame = Objects.requireNonNull(inboundFrame, "inboundFrame must not be null");
        this.sessionFailure = Objects.requireNonNull(sessionFailure, "sessionFailure must not be null");
        this.stub = InventoryServiceGrpc.newStub(routedChannel(channel, instanceId));
        this.running = new AtomicBoolean();
        this.reconnectPending = new AtomicBoolean();
        this.generation = new AtomicLong();
        this.activeCall = new AtomicReference<>();
    }

    /**
     * Opens this shard's multiplexed stream exactly once until stopped.
     */
    public void start() {
        if (running.compareAndSet(false, true)) {
            openStream();
        }
    }

    /**
     * Sends one frame to this session when its bidi call is ready.
     *
     * @param frame correlated request frame
     */
    public void send(final CorrelatedFrame frame) {
        Objects.requireNonNull(frame, "frame must not be null");
        final ClientCallStreamObserver<StreamFrame> call = activeCall.get();
        if (running.get() && call != null) {
            call.onNext(frame.frame());
        } else {
            throw new IllegalStateException("Shard session is not ready");
        }
    }

    /**
     * Cancels this shard stream without shutting down the shared channel or scheduler.
     */
    public void stop() {
        if (running.compareAndSet(true, false)) {
            generation.incrementAndGet();
            final ClientCallStreamObserver<StreamFrame> call = activeCall.getAndSet(null);
            if (call != null) {
                call.cancel("Shard session stopped", null);
            }
        }
    }

    /**
     * Reports whether this shard session is active.
     *
     * @return true while the session owns a gRPC call or reconnect task
     */
    public boolean isRunning() {
        return running.get();
    }

    private void openStream() {
        if (running.get()) {
            final long currentGeneration = generation.incrementAndGet();
            stub.multiplexedSession(new ClientResponseObserver<StreamFrame, StreamFrame>() {
                @Override
                public void beforeStart(final ClientCallStreamObserver<StreamFrame> requestStream) {
                    if (isCurrent(currentGeneration)) {
                        activeCall.set(requestStream);
                    } else {
                        requestStream.cancel("Shard stream superseded", null);
                    }
                }

                @Override
                public void onNext(final StreamFrame response) {
                    if (isCurrent(currentGeneration)) {
                        if (response.getCorrelationId().isBlank()) {
                            sessionFailure.accept(
                                    new IllegalArgumentException("Server response has a blank correlation id"));
                        } else {
                            inboundFrame.accept(new CorrelatedFrame(response));
                        }
                    }
                }

                @Override
                public void onError(final Throwable throwable) {
                    handleFailure(currentGeneration, throwable);
                }

                @Override
                public void onCompleted() {
                    handleFailure(currentGeneration,
                            Status.UNAVAILABLE.withDescription("Shard stream completed").asRuntimeException());
                }
            });
        }
    }

    private boolean isCurrent(final long currentGeneration) {
        return running.get() && generation.get() == currentGeneration;
    }

    private void handleFailure(final long currentGeneration, final Throwable throwable) {
        if (isCurrent(currentGeneration)) {
            activeCall.set(null);
            sessionFailure.accept(throwable);
            scheduleReconnect();
        }
    }

    private void scheduleReconnect() {
        if (running.get() && reconnectPending.compareAndSet(false, true)) {
            try {
                scheduler.schedule(() -> {
                    reconnectPending.set(false);
                    openStream();
                }, reconnectDelay, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException exception) {
                reconnectPending.set(false);
                running.set(false);
                activeCall.set(null);
            }
        }
    }

    private static Channel routedChannel(final ManagedChannel channel, final String instanceId) {
        return io.grpc.ClientInterceptors.intercept(channel, new ClientInterceptor() {
            @Override
            public <R, S> ClientCall<R, S> interceptCall(
                    final MethodDescriptor<R, S> method,
                    final CallOptions callOptions,
                    final Channel next) {
                final ClientCall<R, S> delegate = next.newCall(method, callOptions);
                return new ForwardingClientCall.SimpleForwardingClientCall<>(delegate) {
                    @Override
                    public void start(final Listener<S> responseListener, final Metadata headers) {
                        headers.put(RoutingHeaders.TARGET_INSTANCE, instanceId);
                        super.start(responseListener, headers);
                    }
                };
            }
        });
    }
}