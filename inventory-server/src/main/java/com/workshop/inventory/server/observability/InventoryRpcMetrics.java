package com.workshop.inventory.server.observability;

import io.grpc.Status;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Records gRPC server timings, request distribution, active streams, retries, and transport failures.
 */
public final class InventoryRpcMetrics {

    private static final String METRIC_PREFIX = "workshop.inventory.grpc";
    private static final String POD_TAG = "pod";

    private final MeterRegistry registry;
    private final String podId;
    private final AtomicInteger activeStreams;

    /**
     * Creates metrics for one inventory pod and registers its active-stream gauge.
     *
     * @param registry Micrometer registry
     * @param podId stable instance identifier used for per-pod dimensions
     */
    public InventoryRpcMetrics(final MeterRegistry registry, final String podId) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        if (podId == null || podId.isBlank()) {
            throw new IllegalArgumentException("podId must not be blank");
        }
        this.podId = podId;
        this.activeStreams = new AtomicInteger();
        Gauge.builder(METRIC_PREFIX + ".active.streams", activeStreams, AtomicInteger::get)
                .tag(POD_TAG, podId)
                .description("Active inventory gRPC streams on this pod")
                .register(registry);
    }

    /**
     * Starts timing an RPC and increments its per-pod request counter.
     *
     * @param rpcName generated gRPC operation name
     * @param streaming true for a live or server-streaming RPC
     * @return idempotently finishable measurement token
     */
    public Measurement begin(final String rpcName, final boolean streaming) {
        if (rpcName == null || rpcName.isBlank()) {
            throw new IllegalArgumentException("rpcName must not be blank");
        }
        registry.counter(METRIC_PREFIX + ".requests", POD_TAG, podId, "rpc", rpcName).increment();
        if (streaming) {
            activeStreams.incrementAndGet();
        }
        return new Measurement(rpcName, Timer.start(registry), streaming);
    }

    /**
     * Increments the per-pod retry counter for an idempotency replay.
     */
    public void recordRetry() {
        registry.counter(METRIC_PREFIX + ".retries", POD_TAG, podId).increment();
    }

    /**
     * Stops a measurement once and records duration and significant gRPC status rates.
     *
     * @param measurement token created by {@link #begin(String, boolean)}
     * @param status final gRPC status
     */
    public void finish(final Measurement measurement, final Status.Code status) {
        finish(measurement, status, true);
    }

    /**
     * Stops a measurement once and optionally assigns failure-rate accounting to an enclosing frame.
     *
     * @param measurement token created by {@link #begin(String, boolean)}
     * @param status final gRPC status
     * @param countFailure true when this measurement owns ABORTED/UNAVAILABLE counting
     */
    public void finish(
            final Measurement measurement, final Status.Code status, final boolean countFailure) {
        Objects.requireNonNull(measurement, "measurement must not be null");
        Objects.requireNonNull(status, "status must not be null");
        if (measurement.finishOnce()) {
            if (measurement.streaming()) {
                activeStreams.decrementAndGet();
            }
            final Timer timer = Timer.builder(METRIC_PREFIX + ".rpc.duration")
                    .tag(POD_TAG, podId)
                    .tag("rpc", measurement.rpcName())
                    .tag("status", status.name())
                    .description("Inventory gRPC server call latency")
                    .register(registry);
            measurement.timer().stop(timer);
            if (countFailure && (status == Status.Code.ABORTED || status == Status.Code.UNAVAILABLE)) {
                registry.counter(METRIC_PREFIX + ".failures", POD_TAG, podId, "status", status.name())
                        .increment();
            }
        }
    }

    /**
     * Opaque measurement token that protects active-stream accounting against duplicate terminal callbacks.
     */
    public static final class Measurement {

        private final String operationName;
        private final Timer.Sample sample;
        private final boolean isStream;
        private final AtomicBoolean finished;

        private Measurement(final String rpcName, final Timer.Sample timer, final boolean streaming) {
            this.operationName = rpcName;
            this.sample = timer;
            this.isStream = streaming;
            this.finished = new AtomicBoolean();
        }

        private String rpcName() {
            return operationName;
        }

        private Timer.Sample timer() {
            return sample;
        }

        private boolean streaming() {
            return isStream;
        }

        private boolean finishOnce() {
            return finished.compareAndSet(false, true);
        }
    }
}