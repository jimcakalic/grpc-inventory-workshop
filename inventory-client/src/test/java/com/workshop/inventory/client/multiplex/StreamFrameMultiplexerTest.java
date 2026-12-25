package com.workshop.inventory.client.multiplex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.workshop.grpc.inventory.proto.ErrorDetail;
import com.workshop.grpc.inventory.proto.ReserveRequest;
import com.workshop.grpc.inventory.proto.StreamFrame;
import io.micrometer.core.instrument.Counter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Verifies frame correlation, unmatched inbound handling, and fail-fast stream interruption behavior.
 */
class StreamFrameMultiplexerTest {

    @Test
    void correlatesInboundResponseToPendingRequest() throws Exception {
        final List<CorrelatedFrame> sent = new ArrayList<>();
        final StreamFrameMultiplexer multiplexer = createMultiplexer(sent::add);

        final CorrelatedFrame request = new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("corr-1")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-1")
                        .setQuantity(1)
                        .setIdempotencyKey("retry-1"))
                .build());
        final CompletableFuture<CorrelatedFrame> future = multiplexer.send(request, Duration.ofSeconds(5));
        assertEquals(1, sent.size());
        assertThrows(IllegalArgumentException.class, () -> multiplexer.send(request, Duration.ofSeconds(5)));
        final CorrelatedFrame response = new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("corr-1")
                .setErrorDetail(ErrorDetail.newBuilder().setMessage("reserved"))
                .build());
        assertTrue(multiplexer.completeInbound(response));
        assertEquals("reserved", future.get().frame().getErrorDetail().getMessage());
        assertFalse(multiplexer.completeInbound(response));
    }

    @Test
    void failsPendingRequestsOnStreamInterruption() {
        final StreamFrameMultiplexer multiplexer = createMultiplexer(frame -> {});
        final CompletableFuture<CorrelatedFrame> future = multiplexer.send(new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("corr-2")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-2")
                        .setQuantity(1)
                        .setIdempotencyKey("retry-2"))
                .build()), Duration.ofSeconds(5));

        multiplexer.failAllInFlight(new IllegalStateException("stream interruption"));

        final ExecutionException ex = assertThrows(ExecutionException.class, future::get);
        assertEquals("stream interruption", ex.getCause().getMessage());
    }

    @Test
    void unwrapsCompletionFailuresWithAndWithoutCauses() {
        final StreamFrameMultiplexer multiplexer = createMultiplexer(frame -> {});
        final CompletableFuture<CorrelatedFrame> wrapped = multiplexer.send(request("wrapped", "SKU-W"), Duration.ofSeconds(5));
        multiplexer.failAllInFlight(new CompletionException(new IllegalStateException("wrapped failure")));
        final ExecutionException wrappedFailure = assertThrows(ExecutionException.class, wrapped::get);
        assertEquals("wrapped failure", wrappedFailure.getCause().getMessage());

        final CompletableFuture<CorrelatedFrame> withoutCause =
                multiplexer.send(request("without-cause", "SKU-W"), Duration.ofSeconds(5));
        multiplexer.failAllInFlight(new CompletionException((Throwable) null));
        assertThrows(ExecutionException.class, withoutCause::get);
    }

    @Test
    void completesFutureExceptionallyWhenOutboundWriterRejectsFrame() {
        final StreamFrameMultiplexer multiplexer = createMultiplexer(frame -> {
            throw new IllegalStateException("outbound stream unavailable");
        });
        final CompletableFuture<CorrelatedFrame> future = multiplexer.send(new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("corr-3")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-3")
                        .setQuantity(1)
                        .setIdempotencyKey("retry-3"))
                .build()), Duration.ofSeconds(5));

        assertThrows(ExecutionException.class, future::get);
    }

    @Test
    void failsOnlyRequestsOwnedByAnInterruptedShardSession() {
        final StreamFrameMultiplexer multiplexer = createMultiplexer(frame -> {});
        final CorrelatedFrame firstRequest = request("first", "SKU-A");
        final CorrelatedFrame secondRequest = request("second", "SKU-B");
        final CompletableFuture<CorrelatedFrame> firstFuture = multiplexer.send(firstRequest, Duration.ofSeconds(5));
        final CompletableFuture<CorrelatedFrame> secondFuture = multiplexer.send(secondRequest, Duration.ofSeconds(5));

        multiplexer.failMatchingInFlight(
                frame -> "SKU-A".equals(frame.frame().getReserveRequest().getSku()),
                new IllegalStateException("shard interrupted"));

        assertThrows(ExecutionException.class, firstFuture::get);
        assertFalse(secondFuture.isDone());
        assertTrue(multiplexer.completeInbound(response("second")));
        assertEquals("second", secondFuture.join().correlationId());
    }

    @Test
    void preservesAResponseThatArrivesWhileShardFailureIsSelected() {
        final StreamFrameMultiplexer multiplexer = createMultiplexer(frame -> {});
        final CorrelatedFrame request = request("racing-response", "SKU-RACE");
        final CompletableFuture<CorrelatedFrame> future = multiplexer.send(request, Duration.ofSeconds(5));
        final CorrelatedFrame response = response("racing-response");

        multiplexer.failMatchingInFlight(pending -> {
            assertTrue(multiplexer.completeInbound(response));
            return true;
        }, new IllegalStateException("session interrupted"));

        assertEquals("completed", future.join().frame().getErrorDetail().getMessage());
    }

    @Test
    void expiresOverdueFrameRemovesItAndCountsTimeout() throws Exception {
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final ScheduledFuture<?> scheduledTask = mock(ScheduledFuture.class);
        final AtomicReference<Runnable> expiry = new AtomicReference<>();
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(invocation -> {
            expiry.set(invocation.getArgument(0));
            return scheduledTask;
        });
        final Counter timeoutCounter = mock(Counter.class);
        final AdjustableClock clock = new AdjustableClock(Instant.parse("2026-01-01T00:00:00Z"));
        final StreamFrameMultiplexer multiplexer = new StreamFrameMultiplexer(
                frame -> {}, 1, scheduler, clock, timeoutCounter);
        final CompletableFuture<CorrelatedFrame> future = multiplexer.send(request("deadline", "SKU-D"), Duration.ofSeconds(3));

        clock.advance(Duration.ofSeconds(3));
        expiry.get().run();

        final ExecutionException error = assertThrows(ExecutionException.class, future::get);
        assertTrue(error.getCause() instanceof FrameTimeoutException);
        assertFalse(multiplexer.completeInbound(response("deadline")));
        final CompletableFuture<CorrelatedFrame> replacement =
                multiplexer.send(request("after-deadline", "SKU-D"), Duration.ofSeconds(3));
        assertFalse(replacement.isDone());
        verify(timeoutCounter).increment();
    }

    @Test
    void reschedulesEarlyDeadlineCallbackAndIgnoresCallbackAfterResponse() {
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final AtomicReference<Runnable> expiry = new AtomicReference<>();
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(invocation -> {
            expiry.set(invocation.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        final AdjustableClock clock = new AdjustableClock(Instant.parse("2026-01-01T00:00:00Z"));
        final StreamFrameMultiplexer multiplexer = new StreamFrameMultiplexer(
                frame -> {}, 2, scheduler, clock, mock(Counter.class));
        final CompletableFuture<CorrelatedFrame> pending =
                multiplexer.send(request("rescheduled", "SKU-T"), Duration.ofSeconds(4));
        final Runnable firstCallback = expiry.get();

        firstCallback.run();
        assertFalse(pending.isDone());
        assertFalse(firstCallback.equals(expiry.get()));
        clock.advance(Duration.ofSeconds(4));
        expiry.get().run();
        assertTrue(pending.isCompletedExceptionally());

        final CompletableFuture<CorrelatedFrame> completed =
                multiplexer.send(request("late-callback", "SKU-T"), Duration.ofSeconds(4));
        assertTrue(multiplexer.completeInbound(response("late-callback")));
        expiry.get().run();
        assertFalse(completed.isCompletedExceptionally());
    }

    @Test
    void validatesPerFrameDeadlinesBeforeAdmission() {
        final StreamFrameMultiplexer multiplexer = createMultiplexer(frame -> {});

        assertThrows(NullPointerException.class, () -> multiplexer.send(request("null-timeout", "SKU"), null));
        assertThrows(IllegalArgumentException.class,
                () -> multiplexer.send(request("zero-timeout", "SKU"), Duration.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> multiplexer.send(request("negative-timeout", "SKU"), Duration.ofNanos(-1)));
        assertThrows(IllegalArgumentException.class,
                () -> multiplexer.send(request("large-timeout", "SKU"), Duration.ofSeconds(Long.MAX_VALUE)));
        assertThrows(IllegalArgumentException.class,
                () -> new StreamFrameMultiplexer(frame -> {}, 0, mock(ScheduledExecutorService.class),
                        Clock.systemUTC(), mock(Counter.class)));
    }

    @Test
    void handlesClockAndNanosecondDeadlineRangeLimits() {
        final AdjustableClock maximumClock = new AdjustableClock(Instant.MAX);
        final StreamFrameMultiplexer unrepresentableInstant = new StreamFrameMultiplexer(
                frame -> {}, 1, mock(ScheduledExecutorService.class), maximumClock, mock(Counter.class));
        assertThrows(IllegalArgumentException.class,
                () -> unrepresentableInstant.send(request("instant-overflow", "SKU"), Duration.ofSeconds(1)));

        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
                .thenReturn(mock(ScheduledFuture.class));
        final StreamFrameMultiplexer nanosOverflow = new StreamFrameMultiplexer(
                frame -> {}, 1, scheduler, Clock.systemUTC(), mock(Counter.class));
        final CompletableFuture<CorrelatedFrame> future = nanosOverflow.send(
                request("nanos-overflow", "SKU"), Duration.ofSeconds(10_000_000_000L));

        assertTrue(future.isCompletedExceptionally());
    }

    @Test
    void cancelsTheScheduledTaskIfDeadlineExpiresDuringRegistration() {
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final ScheduledFuture<?> scheduledTask = mock(ScheduledFuture.class);
        final AdjustableClock clock = new AdjustableClock(Instant.parse("2026-01-01T00:00:00Z"));
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(invocation -> {
            clock.advance(Duration.ofSeconds(2));
            ((Runnable) invocation.getArgument(0)).run();
            return scheduledTask;
        });
        final StreamFrameMultiplexer multiplexer = new StreamFrameMultiplexer(
                frame -> {}, 1, scheduler, clock, mock(Counter.class));

        final CompletableFuture<CorrelatedFrame> future =
                multiplexer.send(request("expired-during-registration", "SKU"), Duration.ofSeconds(1));

        assertTrue(future.isCompletedExceptionally());
        verify(scheduledTask).cancel(false);
    }

    @Test
    void countsOnlyTimeoutsThatWinAgainstCallerCancellation() {
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final ScheduledFuture<?> scheduledTask = mock(ScheduledFuture.class);
        final AtomicReference<Runnable> expiry = new AtomicReference<>();
        final AtomicReference<CompletableFuture<CorrelatedFrame>> pendingFuture = new AtomicReference<>();
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(invocation -> {
            expiry.set(invocation.getArgument(0));
            return scheduledTask;
        });
        when(scheduledTask.cancel(false)).thenAnswer(invocation -> pendingFuture.get().cancel(false));
        final Counter timeoutCounter = mock(Counter.class);
        final AdjustableClock clock = new AdjustableClock(Instant.parse("2026-01-01T00:00:00Z"));
        final StreamFrameMultiplexer multiplexer = new StreamFrameMultiplexer(
                frame -> {}, 1, scheduler, clock, timeoutCounter);
        final CompletableFuture<CorrelatedFrame> future =
                multiplexer.send(request("cancel-wins", "SKU"), Duration.ofSeconds(1));
        pendingFuture.set(future);
        clock.advance(Duration.ofSeconds(1));

        expiry.get().run();

        assertTrue(future.isCancelled());
        verify(timeoutCounter, never()).increment();
    }

    @Test
    void rejectsNewFrameWhenInFlightCapacityIsSaturated() {
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
                .thenReturn(mock(ScheduledFuture.class));
        final StreamFrameMultiplexer multiplexer = new StreamFrameMultiplexer(
                frame -> {}, 1, scheduler, Clock.systemUTC(), mock(Counter.class));
        final CompletableFuture<CorrelatedFrame> admitted =
                multiplexer.send(request("capacity-one", "SKU-C"), Duration.ofSeconds(10));
        final CompletableFuture<CorrelatedFrame> rejected =
                multiplexer.send(request("capacity-two", "SKU-C"), Duration.ofSeconds(10));

        assertFalse(admitted.isDone());
        final CompletionException capacityError = assertThrows(CompletionException.class, rejected::join);
        assertTrue(capacityError.getCause() instanceof InFlightCapacityException);
        assertTrue(multiplexer.completeInbound(response("capacity-one")));
        assertFalse(multiplexer.send(request("capacity-restored", "SKU-C"), Duration.ofSeconds(10)).isDone());
    }

    @Test
    void removesCancelledRequestSoItsCorrelationAndCapacityCanBeReused() {
        final StreamFrameMultiplexer multiplexer = createMultiplexer(frame -> {}, 1);
        final CompletableFuture<CorrelatedFrame> cancelled =
                multiplexer.send(request("reusable", "SKU-R"), Duration.ofSeconds(10));

        assertTrue(cancelled.cancel(false));
        final CompletableFuture<CorrelatedFrame> replacement =
                multiplexer.send(request("reusable", "SKU-R"), Duration.ofSeconds(10));

        assertFalse(replacement.isDone());
        assertTrue(multiplexer.completeInbound(response("reusable")));
    }

    @Test
    void freesCapacityWhenDeadlineSchedulerRejectsRequest() {
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
                .thenThrow(new RejectedExecutionException("deadline scheduler stopped"))
                .thenReturn(mock(ScheduledFuture.class));
        final StreamFrameMultiplexer multiplexer = new StreamFrameMultiplexer(
                frame -> {}, 1, scheduler, Clock.systemUTC(), mock(Counter.class));

        final CompletableFuture<CorrelatedFrame> rejectedByScheduler =
                multiplexer.send(request("scheduler-rejected", "SKU-S"), Duration.ofSeconds(10));
        assertTrue(rejectedByScheduler.isCompletedExceptionally());
        final CompletableFuture<CorrelatedFrame> acceptedAfterFailure =
                multiplexer.send(request("scheduler-recovered", "SKU-S"), Duration.ofSeconds(10));

        assertFalse(acceptedAfterFailure.isDone());
    }

    @Test
    void enforcesCapacityForConcurrentAdmissions() throws Exception {
        final StreamFrameMultiplexer multiplexer = createMultiplexer(frame -> {}, 1);
        final ExecutorService callers = Executors.newFixedThreadPool(2);
        final CyclicBarrier start = new CyclicBarrier(2);
        try {
            final CompletableFuture<CompletableFuture<CorrelatedFrame>> first = CompletableFuture.supplyAsync(
                    () -> sendAfterBarrier(start, multiplexer, request("parallel-one", "SKU-P")), callers);
            final CompletableFuture<CompletableFuture<CorrelatedFrame>> second = CompletableFuture.supplyAsync(
                    () -> sendAfterBarrier(start, multiplexer, request("parallel-two", "SKU-P")), callers);
            final List<CompletableFuture<CorrelatedFrame>> results = List.of(first.get(), second.get());

            assertEquals(1, results.stream().filter(future -> !future.isDone()).count());
            assertEquals(1, results.stream().filter(CompletableFuture::isCompletedExceptionally).count());
        } finally {
            callers.shutdownNow();
        }
    }

    private StreamFrameMultiplexer createMultiplexer(final java.util.function.Consumer<CorrelatedFrame> writer) {
        return createMultiplexer(writer, 128);
    }

    private StreamFrameMultiplexer createMultiplexer(
            final java.util.function.Consumer<CorrelatedFrame> writer,
            final int maxInFlight) {
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
                .thenReturn(mock(ScheduledFuture.class));
        return new StreamFrameMultiplexer(writer, maxInFlight, scheduler, Clock.systemUTC(), mock(Counter.class));
    }

    private CompletableFuture<CorrelatedFrame> sendAfterBarrier(
            final CyclicBarrier start,
            final StreamFrameMultiplexer multiplexer,
            final CorrelatedFrame request) {
        try {
            start.await();
        } catch (Exception exception) {
            throw new IllegalStateException("Concurrent send barrier failed", exception);
        }
        return multiplexer.send(request, Duration.ofSeconds(10));
    }

    /** Supplies controllable UTC time to deadline tests without wall-clock waiting. */
    private static final class AdjustableClock extends Clock {

        private final AtomicReference<Instant> currentInstant;

        private AdjustableClock(final Instant initialInstant) {
            currentInstant = new AtomicReference<>(initialInstant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return currentInstant.get();
        }

        private void advance(final Duration duration) {
            currentInstant.updateAndGet(instant -> instant.plus(duration));
        }
    }

    private static CorrelatedFrame request(final String correlationId, final String sku) {
        return new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId(correlationId)
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku(sku)
                        .setQuantity(1)
                        .setIdempotencyKey("retry-" + correlationId))
                .build());
    }

    private static CorrelatedFrame response(final String correlationId) {
        return new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId(correlationId)
                .setErrorDetail(ErrorDetail.newBuilder().setMessage("completed"))
                .build());
    }
}
