package com.workshop.transport.telemetry;

import io.grpc.Status;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Records transport SLIs with bounded method labels and finite side, direction, and status tags.
 */
public final class GrpcTransportMetrics {

    private final MeterRegistry registry;
    private final AtomicLong activeFrames;
    private final Counter frameTimeouts;
    private final ConcurrentMap<RpcKey, AtomicLong> activeCalls;
    private final ConcurrentMap<RpcKey, AtomicLong> activeStreams;
    private final MethodTagLimiter methodTagLimiter;

    /**
     * Registers thread-safe transport gauges and timeout accounting in an application Micrometer registry.
     *
     * @param registry Spring-managed meter registry
     * @param methodTagLimit maximum distinct method values before aggregation
     */
    public GrpcTransportMetrics(final MeterRegistry registry, final int methodTagLimit) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        methodTagLimiter = new MethodTagLimiter(methodTagLimit);
        activeFrames = new AtomicLong();
        activeCalls = new ConcurrentHashMap<>();
        activeStreams = new ConcurrentHashMap<>();
        registry.gauge("grpc.transport.frames.active", Tags.of("side", "client"), activeFrames);
        frameTimeouts = Counter.builder("grpc.transport.frames.timeouts")
                .tag("side", "client")
                .register(registry);
    }

    /**
     * Begins recording one RPC and returns its thread-safe completion handle. Distinct method labels
     * beyond the configured budget are aggregated under {@code __overflow__}.
     *
     * @param side fixed transport side, either {@code client} or {@code server}
     * @param method gRPC fully qualified method name
     * @return one-shot RPC measurement
     */
    public RpcMeasurement startRpc(final String side, final String method) {
        return startRpc(side, method, false);
    }

    /**
     * Begins an RPC measurement and, for streaming methods, an active-stream gauge.
     *
     * @param side fixed transport side, either {@code client} or {@code server}
     * @param method gRPC fully qualified method name
     * @param streaming true for client-, server-, or bidirectional-streaming methods
     * @return one-shot RPC measurement
     */
    public RpcMeasurement startRpc(final String side, final String method, final boolean streaming) {
        validateSide(side);
        if (method == null || method.isBlank()) {
            throw new IllegalArgumentException("method must not be blank");
        }
        final RpcKey key = new RpcKey(side, methodTagLimiter.select(method));
        final AtomicLong active = activeCalls.computeIfAbsent(key, this::registerActiveGauge);
        active.incrementAndGet();
        final AtomicLong activeStream = streaming ? activeStreams.computeIfAbsent(key, this::registerActiveStreamGauge) : null;
        if (activeStream != null) {
            activeStream.incrementAndGet();
        }
        Counter.builder("grpc.transport.rpc.calls").tags(key.tags()).register(registry).increment();
        return new RpcMeasurement(this, key, active, activeStream, System.nanoTime());
    }

    /**
     * Marks a logical correlated frame as admitted to the client stream.
     */
    public void frameStarted() {
        activeFrames.incrementAndGet();
    }

    /**
     * Marks a logical correlated frame as removed from the in-flight map.
     */
    public void frameFinished() {
        activeFrames.decrementAndGet();
    }

    /**
     * Records one expired correlated-frame deadline.
     */
    public void frameTimedOut() {
        frameTimeouts.increment();
    }

    private AtomicLong registerActiveGauge(final RpcKey key) {
        final AtomicLong active = new AtomicLong();
        registry.gauge("grpc.transport.rpc.active", key.tags(), active);
        return active;
    }


    private AtomicLong registerActiveStreamGauge(final RpcKey key) {
        final AtomicLong active = new AtomicLong();
        registry.gauge("grpc.transport.streams.active", key.tags(), active);
        return active;
    }

    private void recordMessage(final RpcKey key, final String direction) {
        Counter.builder("grpc.transport.rpc.messages")
                .tags(key.tags().and("direction", direction))
                .register(registry)
                .increment();
    }

    private void complete(
            final RpcKey key,
            final AtomicLong active,
            final AtomicLong activeStream,
            final long startedNanos,
            final Status.Code status) {
        final String statusTag = status.name().toLowerCase(Locale.ROOT);
        active.decrementAndGet();
        if (activeStream != null) {
            activeStream.decrementAndGet();
        }
        Counter.builder("grpc.transport.rpc.outcomes")
                .tags(key.tags().and("status", statusTag))
                .register(registry)
                .increment();
        Timer.builder("grpc.transport.rpc.duration")
                .tags(key.tags().and("status", statusTag))
                .register(registry)
                .record(System.nanoTime() - startedNanos, TimeUnit.NANOSECONDS);
    }

    private static void validateSide(final String side) {
        if (!"client".equals(side) && !"server".equals(side)) {
            throw new IllegalArgumentException("side must be client or server");
        }
    }

    private record RpcKey(String side, String method) {

        private Tags tags() {
            return Tags.of("side", side, "method", method);
        }
    }

    /**
     * Thread-safe one-shot recorder for the lifecycle and message counts of one RPC.
     */
    public static final class RpcMeasurement {

        private final GrpcTransportMetrics owner;
        private final RpcKey key;
        private final AtomicLong active;
        private final AtomicLong activeStream;
        private final long startedNanos;
        private final AtomicBoolean completed;

        private RpcMeasurement(
                final GrpcTransportMetrics owner,
                final RpcKey key,
                final AtomicLong active,
                final AtomicLong activeStream,
                final long startedNanos) {
            this.owner = owner;
            this.key = key;
            this.active = active;
            this.activeStream = activeStream;
            this.startedNanos = startedNanos;
            completed = new AtomicBoolean();
        }

        /** Records one outbound or inbound request message. */
        public void recordRequest() {
            owner.recordMessage(key, "request");
        }

        /** Records one outbound or inbound response message. */
        public void recordResponse() {
            owner.recordMessage(key, "response");
        }

        /**
         * Completes the measurement once; racing cancellation and terminal callbacks are harmless.
         *
         * @param status final gRPC status code
         */
        public void complete(final Status.Code status) {
            Objects.requireNonNull(status, "status must not be null");
            if (completed.compareAndSet(false, true)) {
                owner.complete(key, active, activeStream, startedNanos, status);
            }
        }
    }
}