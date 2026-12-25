package com.workshop.inventory.client.multiplex;

import java.time.Duration;
import java.time.Clock;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import io.micrometer.core.instrument.Counter;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Adapts the inventory protobuf frame contract to the domain-independent transport multiplexer.
 *
 * <p>The transport module owns pending requests, backpressure, deadlines, and metrics. This compatibility adapter
 * translates transport failures into the inventory-client exception types retained by existing API callers.
 */
@SuppressWarnings("PMD.DoNotUseThreads")
public final class StreamFrameMultiplexer {

    private final com.workshop.transport.client.StreamFrameMultiplexer<CorrelatedFrame> delegate;
    private final int maxInFlight;

    /**
     * Creates a bounded multiplexer bound to an outbound stream writer and deadline scheduler.
     *
     * @param outboundWriter callback that transmits a frame onto the active gRPC stream
     * @param maxInFlight maximum number of concurrent requests
     * @param scheduler externally managed deadline scheduler
     * @param clock clock used to validate deadline expiration
     * @param timeoutCounter Micrometer counter incremented for expired frames
     */
    public StreamFrameMultiplexer(
            final Consumer<CorrelatedFrame> outboundWriter,
            final int maxInFlight,
            final ScheduledExecutorService scheduler,
            final Clock clock,
            final Counter timeoutCounter) {
        this.delegate = new com.workshop.transport.client.StreamFrameMultiplexer<>(
                outboundWriter, maxInFlight, scheduler, clock, timeoutCounter);
        this.maxInFlight = maxInFlight;
    }

    /**
     * Registers an in-flight correlation future and writes the outbound frame.
     *
     * @param frame outbound frame to send
     * @param timeout duration after which the pending request expires
     * @return future completed when a matching inbound frame arrives
     */
    public CompletableFuture<CorrelatedFrame> send(final CorrelatedFrame frame, final Duration timeout) {
        Objects.requireNonNull(frame, "frame must not be null");
        return adaptFailure(delegate.send(frame, timeout), frame, timeout);
    }

    /**
     * Routes an inbound response frame to its waiting caller future.
     *
     * @param frame inbound frame received from the server stream
     * @return {@code true} if a waiting caller was completed; {@code false} if no entry matched
     */
    public boolean completeInbound(final CorrelatedFrame frame) {
        return delegate.completeInbound(frame);
    }

    /**
     * Fails all pending in-flight futures following a stream interruption.
     *
     * @param cause root failure describing the stream interruption
     */
    public void failAllInFlight(final Throwable cause) {
        delegate.failAllInFlight(cause);
    }

    /**
     * Fails only pending requests routed through one interrupted shard session.
     *
     * @param requestSelector predicate identifying frames owned by the failed session
     * @param cause stream interruption cause
     */
    public void failMatchingInFlight(final Predicate<CorrelatedFrame> requestSelector, final Throwable cause) {
        delegate.failMatchingInFlight(requestSelector, cause);
    }

    private CompletableFuture<CorrelatedFrame> adaptFailure(
            final CompletableFuture<CorrelatedFrame> transportFuture,
            final CorrelatedFrame frame,
            final Duration timeout) {
        final CompletableFuture<CorrelatedFrame> inventoryFuture = new CompletableFuture<>();
        transportFuture.whenComplete((response, failure) -> {
            if (failure == null) {
                inventoryFuture.complete(response);
            } else {
                inventoryFuture.completeExceptionally(adaptException(failure, frame, timeout));
            }
        });
        inventoryFuture.whenComplete((response, failure) -> {
            if (inventoryFuture.isCancelled()) {
                transportFuture.cancel(false);
            }
        });
        return inventoryFuture;
    }

    private Throwable adaptException(
            final Throwable failure, final CorrelatedFrame frame, final Duration timeout) {
        final Throwable cause = unwrap(failure);
        Throwable adapted = cause;
        if (cause instanceof com.workshop.transport.client.FrameTimeoutException) {
            adapted = new FrameTimeoutException(frame.correlationId(), timeout);
        } else if (cause instanceof com.workshop.transport.client.InFlightCapacityException) {
            adapted = new InFlightCapacityException(maxInFlight);
        }
        return adapted;
    }

    private Throwable unwrap(final Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }
}
