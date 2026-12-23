package com.workshop.inventory.server.grpc;

import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import io.grpc.Status;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owns terminal accounting for one gRPC streaming call and ignores duplicate terminal callbacks.
 */
public final class InventoryStreamLifecycle {

    private final InventoryRpcMetrics metrics;
    private final InventoryRpcMetrics.Measurement measurement;
    private final AtomicBoolean terminated;

    /**
     * Begins active-stream and latency tracking for a named RPC.
     *
     * @param rpcName RPC operation name
     * @param metrics shard metrics recorder
     */
    public InventoryStreamLifecycle(final String rpcName, final InventoryRpcMetrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.measurement = metrics.begin(rpcName, true);
        this.terminated = new AtomicBoolean();
    }

    /**
     * Finishes the stream once and records its terminal status.
     *
     * @param status final gRPC status
     * @return true only for the callback that performed terminal accounting
     */
    public boolean finish(final Status.Code status) {
        Objects.requireNonNull(status, "status must not be null");
        final boolean firstEvent = terminated.compareAndSet(false, true);
        if (firstEvent) {
            metrics.finish(measurement, status);
        }
        return firstEvent;
    }

    /**
     * Indicates whether a terminal callback has already completed this stream.
     *
     * @return true after the first terminal event
     */
    public boolean isTerminated() {
        return terminated.get();
    }
}