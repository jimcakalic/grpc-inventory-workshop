package com.workshop.inventory.client.multiplex;

import java.util.Objects;
import java.util.ArrayList;
import java.util.List;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;
import io.micrometer.core.instrument.Counter;
import io.grpc.StatusRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Correlates concurrent logical RPC calls over a single bidirectional gRPC stream.
 *
 * <p>Thread-safety guarantee: pending futures are stored in a {@link ConcurrentHashMap}. On stream
 * interruption, every in-flight future is completed exceptionally so callers fail fast and can
 * retry idempotently.
 */
@SuppressWarnings("PMD.DoNotUseThreads")
public final class StreamFrameMultiplexer {

    private static final Logger LOG = LoggerFactory.getLogger(StreamFrameMultiplexer.class);

    private final ConcurrentMap<String, PendingRequest> inFlight = new ConcurrentHashMap<>();
    private final ReentrantLock pendingLock = new ReentrantLock();
    private final Consumer<CorrelatedFrame> outboundWriter;
    private final ScheduledExecutorService scheduler;
    private final Clock clock;
    private final Counter timeoutCounter;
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
        this.outboundWriter = Objects.requireNonNull(outboundWriter, "outboundWriter must not be null");
        if (maxInFlight <= 0) {
            throw new IllegalArgumentException("maxInFlight must be positive");
        }
        this.maxInFlight = maxInFlight;
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.timeoutCounter = Objects.requireNonNull(timeoutCounter, "timeoutCounter must not be null");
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
        final Instant deadline = deadlineFor(timeout);
        final CompletableFuture<CorrelatedFrame> future = new CompletableFuture<>();
        final PendingRequest pending = new PendingRequest(frame, future, deadline, timeout);
        if (!registerAndWrite(frame, pending)) {
            future.completeExceptionally(new InFlightCapacityException(maxInFlight));
        }
        return future;
    }

    private Instant deadlineFor(final Duration timeout) {
        Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        try {
            return clock.instant().plus(timeout);
        } catch (DateTimeException | ArithmeticException exception) {
            throw new IllegalArgumentException("timeout exceeds supported deadline range", exception);
        }
    }

    private boolean registerAndWrite(final CorrelatedFrame frame, final PendingRequest pending) {
        pendingLock.lock();
        try {
            final boolean accepted = inFlight.size() < maxInFlight;
            if (accepted) {
                final PendingRequest existing = inFlight.putIfAbsent(frame.correlationId(), pending);
                if (existing != null) {
                    throw new IllegalArgumentException("Duplicate in-flight correlationId: " + frame.correlationId());
                }
                pending.future().whenComplete((response, failure) -> removeCancelled(frame.correlationId(), pending));
                try {
                    scheduleTimeout(frame.correlationId(), pending, pending.timeout());
                    outboundWriter.accept(frame);
                } catch (RejectedExecutionException
                        | IllegalArgumentException
                        | IllegalStateException
                        | ArithmeticException
                        | StatusRuntimeException exception) {
                    inFlight.remove(frame.correlationId(), pending);
                    pending.cancelTimeout();
                    pending.future().completeExceptionally(exception);
                }
            }
            return accepted;
        } finally {
            pendingLock.unlock();
        }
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
            pending.cancelTimeout();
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
        pendingRequests.forEach(pending -> {
            pending.cancelTimeout();
            pending.future().completeExceptionally(cause);
        });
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
        failedRequests.forEach(pending -> {
            pending.cancelTimeout();
            pending.future().completeExceptionally(cause);
        });
    }

    private void scheduleTimeout(
            final String correlationId,
            final PendingRequest pending,
            final Duration delay) {
        final ScheduledFuture<?> task = scheduler.schedule(
                () -> expire(correlationId, pending), delay.toNanos(), TimeUnit.NANOSECONDS);
        pending.timeoutTask().set(task);
        if (pending.future().isDone()) {
            pending.cancelTimeout();
        }
    }

    private void expire(final String correlationId, final PendingRequest pending) {
        boolean expired = false;
        pendingLock.lock();
        try {
            final boolean active = pending.equals(inFlight.get(correlationId));
            if (active) {
                final Duration remaining = Duration.between(clock.instant(), pending.deadline());
                if (remaining.compareTo(Duration.ZERO) > 0) {
                    scheduleTimeout(correlationId, pending, remaining);
                } else {
                    expired = inFlight.remove(correlationId, pending);
                }
            }
        } finally {
            pendingLock.unlock();
        }
        if (expired) {
            pending.cancelTimeout();
            if (pending.future().completeExceptionally(new FrameTimeoutException(correlationId, pending.timeout()))) {
                timeoutCounter.increment();
            }
        }
    }

    private void removeCancelled(final String correlationId, final PendingRequest pending) {
        if (pending.future().isCancelled()) {
            pendingLock.lock();
            try {
                inFlight.remove(correlationId, pending);
            } finally {
                pendingLock.unlock();
            }
            pending.cancelTimeout();
        }
    }

    private record PendingRequest(
            CorrelatedFrame request,
            CompletableFuture<CorrelatedFrame> future,
            Instant deadline,
            Duration timeout,
            AtomicReference<ScheduledFuture<?>> timeoutTask) {

        private PendingRequest(
                final CorrelatedFrame request,
                final CompletableFuture<CorrelatedFrame> future,
                final Instant deadline,
                final Duration timeout) {
            this(request, future, deadline, timeout, new AtomicReference<>());
        }

        private void cancelTimeout() {
            final ScheduledFuture<?> task = timeoutTask.getAndSet(null);
            if (task != null) {
                task.cancel(false);
            }
        }
    }
}
