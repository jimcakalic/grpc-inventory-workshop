package com.workshop.inventory.client.multiplex;

import java.util.Objects;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Correlates concurrent logical RPC calls over a single bidirectional gRPC stream.
 *
 * <p>Thread-safety guarantee: pending futures are stored in a {@link ConcurrentHashMap}. On stream
 * interruption, every in-flight future is completed exceptionally so callers fail fast and can
 * retry idempotently.
 */
public final class StreamFrameMultiplexer {

    private static final Logger LOG = LoggerFactory.getLogger(StreamFrameMultiplexer.class);

    private final ConcurrentMap<String, PendingRequest> inFlight = new ConcurrentHashMap<>();
    private final ReentrantLock pendingLock = new ReentrantLock();
    private final Consumer<CorrelatedFrame> outboundWriter;

    /**
     * Creates a multiplexer bound to an outbound stream writer.
     *
     * @param outboundWriter callback that transmits a frame onto the active gRPC stream
     */
    public StreamFrameMultiplexer(final Consumer<CorrelatedFrame> outboundWriter) {
        this.outboundWriter = Objects.requireNonNull(outboundWriter, "outboundWriter must not be null");
    }

    /**
     * Registers an in-flight correlation future and writes the outbound frame.
     *
     * @param frame outbound frame to send
     * @return future completed when a matching inbound frame arrives
     */
    public CompletableFuture<CorrelatedFrame> send(final CorrelatedFrame frame) {
        Objects.requireNonNull(frame, "frame must not be null");
        final CompletableFuture<CorrelatedFrame> future = new CompletableFuture<>();
        final PendingRequest pending = new PendingRequest(frame, future);
        pendingLock.lock();
        try {
            final PendingRequest existing = inFlight.putIfAbsent(frame.correlationId(), pending);
            if (existing != null) {
                throw new IllegalArgumentException("Duplicate in-flight correlationId: " + frame.correlationId());
            }
            try {
                outboundWriter.accept(frame);
            } catch (IllegalStateException | IllegalArgumentException | io.grpc.StatusRuntimeException exception) {
                inFlight.remove(frame.correlationId(), pending);
                future.completeExceptionally(exception);
            }
        } finally {
            pendingLock.unlock();
        }
        return future;
    }

    /**
     * Routes an inbound response frame to its waiting caller future.
     *
     * @param frame inbound frame received from the server stream
     * @return {@code true} if a waiting caller was completed; {@code false} if no entry matched
     */
    @SuppressWarnings("PMD.GuardLogStatement")
    public boolean completeInbound(final CorrelatedFrame frame) {
        Objects.requireNonNull(frame, "frame must not be null");
        final PendingRequest pending;
        pendingLock.lock();
        try {
            pending = inFlight.remove(frame.correlationId());
        } finally {
            pendingLock.unlock();
        }
        final boolean completed;
        if (pending == null) {
            LOG.warn("Received unmatched inbound frame correlationId={}", frame.correlationId());
            completed = false;
        } else {
            completed = pending.future().complete(frame);
        }
        return completed;
    }

    /**
     * Fails all pending in-flight futures following a stream interruption.
     *
     * @param cause root failure describing the stream interruption
     */
    @SuppressWarnings("PMD.GuardLogStatement")
    public void failAllInFlight(final Throwable cause) {
        Objects.requireNonNull(cause, "cause must not be null");
        final List<PendingRequest> pendingRequests;
        pendingLock.lock();
        try {
            pendingRequests = new ArrayList<>(inFlight.values());
            inFlight.clear();
        } finally {
            pendingLock.unlock();
        }
        pendingRequests.forEach(pending -> pending.future().completeExceptionally(cause));
        LOG.warn("Failed pending correlated requests due to stream interruption: {}", cause.getMessage());
    }

    /**
     * Fails only pending requests routed through one interrupted shard session.
     *
     * @param requestSelector predicate identifying frames owned by the failed session
     * @param cause stream interruption cause
     */
    public void failMatchingInFlight(final Predicate<CorrelatedFrame> requestSelector, final Throwable cause) {
        Objects.requireNonNull(requestSelector, "requestSelector must not be null");
        Objects.requireNonNull(cause, "cause must not be null");
        final List<PendingRequest> failedRequests = new ArrayList<>();
        pendingLock.lock();
        try {
            inFlight.forEach((correlationId, pending) -> {
                if (requestSelector.test(pending.request()) && inFlight.remove(correlationId, pending)) {
                    failedRequests.add(pending);
                }
            });
        } finally {
            pendingLock.unlock();
        }
        failedRequests.forEach(pending -> pending.future().completeExceptionally(cause));
    }

    private record PendingRequest(CorrelatedFrame request, CompletableFuture<CorrelatedFrame> future) {
    }
}
