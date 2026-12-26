package com.workshop.transport.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.workshop.transport.telemetry.GrpcTransportMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Verifies generic correlation, bounded admission, deadline expiration, and interruption cleanup. */
class StreamFrameMultiplexerTest {

    @Test
    void correlatesFramesAndRejectsDuplicateKeys() {
        final AtomicReference<Frame> outbound = new AtomicReference<>();
        final Fixture fixture = new Fixture(outbound::set, 2);
        final Frame request = new Frame("correlation-1");
        final CompletableFuture<Frame> response = fixture.multiplexer().send(request, Duration.ofSeconds(1));

        assertEquals(request, outbound.get());
        assertThrows(IllegalArgumentException.class,
                () -> fixture.multiplexer().send(request, Duration.ofSeconds(1)));
        assertTrue(fixture.multiplexer().completeInbound(new Frame("correlation-1")));
        fixture.expiration().get().run();
        assertEquals("correlation-1", response.join().correlationId());
        assertFalse(fixture.multiplexer().completeInbound(new Frame("correlation-1")));
    }

    @Test
    void expiresOverdueFramesAndCleansCapacity() {
        final Fixture fixture = new Fixture(frame -> { }, 1);
        final CompletableFuture<Frame> response = fixture.multiplexer().send(new Frame("expires"), Duration.ofSeconds(2));
        final CompletableFuture<Frame> saturated = fixture.multiplexer().send(new Frame("reject"), Duration.ofSeconds(2));
        assertThrows(CompletionException.class, saturated::join);

        fixture.clock().advance(Duration.ofSeconds(2));
        fixture.expiration().get().run();
        assertThrows(CompletionException.class, response::join);
        verify(fixture.counter()).increment();
        assertFalse(fixture.multiplexer().completeInbound(new Frame("expires")));
        assertFalse(fixture.multiplexer().send(new Frame("admitted-again"), Duration.ofSeconds(1)).isCompletedExceptionally());
    }

    @Test
    void handlesEarlyTimerFireBySchedulingTheRemainingDeadline() {
        final Fixture fixture = new Fixture(frame -> { }, 1);
        fixture.multiplexer().send(new Frame("early"), Duration.ofSeconds(3));
        fixture.expiration().get().run();
        verify(fixture.scheduler(), org.mockito.Mockito.times(2))
                .schedule(any(Runnable.class), anyLong(), eq(TimeUnit.NANOSECONDS));
        fixture.clock().advance(Duration.ofSeconds(3));
        fixture.expiration().get().run();
        verify(fixture.counter()).increment();
    }

    @Test
    void failsAllAndSelectedRequestsOnStreamInterruption() {
        final Fixture fixture = new Fixture(frame -> { }, 3);
        final CompletableFuture<Frame> selected = fixture.multiplexer().send(new Frame("selected"), Duration.ofSeconds(1));
        final CompletableFuture<Frame> retained = fixture.multiplexer().send(new Frame("retained"), Duration.ofSeconds(1));
        fixture.multiplexer().failMatchingInFlight(
                frame -> frame.correlationId().equals("selected"), new IllegalStateException("session ended"));
        assertThrows(CompletionException.class, selected::join);
        assertFalse(retained.isDone());
        fixture.multiplexer().failAllInFlight(new IllegalStateException("stream ended"));
        assertThrows(CompletionException.class, retained::join);
        fixture.multiplexer().failAllInFlight(new IllegalStateException("no pending requests"));
        assertThrows(NullPointerException.class, () -> fixture.multiplexer().failAllInFlight(null));
        assertThrows(NullPointerException.class, () -> fixture.multiplexer().failMatchingInFlight(null, new RuntimeException()));
        assertThrows(NullPointerException.class, () -> fixture.multiplexer().failMatchingInFlight(frame -> true, null));
    }

    @Test
    void rejectsInvalidArgumentsAndCleansCallerCancellation() {
        final Fixture fixture = new Fixture(frame -> { }, 1);
        assertThrows(NullPointerException.class, () -> fixture.multiplexer().send(null, Duration.ofSeconds(1)));
        assertThrows(NullPointerException.class, () -> fixture.multiplexer().send(new Frame("x"), null));
        assertThrows(IllegalArgumentException.class, () -> fixture.multiplexer().send(new Frame("x"), Duration.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> fixture.multiplexer().send(new Frame("negative"), Duration.ofSeconds(-1)));
        assertThrows(IllegalArgumentException.class, () -> new StreamFrameMultiplexer<Frame>(frame -> { }, 0,
                fixture.scheduler(), fixture.clock(), fixture.counter()));
        assertThrows(NullPointerException.class,
                () -> new StreamFrameMultiplexer<Frame>(null, 1, fixture.scheduler(), fixture.clock(), fixture.counter()));
        assertThrows(NullPointerException.class,
                () -> new StreamFrameMultiplexer<Frame>(frame -> { }, 1, null, fixture.clock(), fixture.counter()));
        assertThrows(NullPointerException.class,
                () -> new StreamFrameMultiplexer<Frame>(frame -> { }, 1, fixture.scheduler(), null, fixture.counter()));
        assertThrows(NullPointerException.class,
                () -> new StreamFrameMultiplexer<Frame>(frame -> { }, 1, fixture.scheduler(), fixture.clock(), null));

        final CompletableFuture<Frame> cancelled = fixture.multiplexer().send(new Frame("cancel"), Duration.ofSeconds(1));
        assertTrue(cancelled.cancel(false));
        assertFalse(fixture.multiplexer().send(new Frame("capacity-reused"), Duration.ofSeconds(1)).isCompletedExceptionally());
    }

    @Test
    void failsWritesAndSchedulerRejectionWithoutLeakingPendingEntries() {
        final Fixture writerFailure = new Fixture(frame -> {
            throw new IllegalStateException("writer unavailable");
        }, 1);
        assertThrows(CompletionException.class,
                () -> writerFailure.multiplexer().send(new Frame("write-failure"), Duration.ofSeconds(1)).join());

        final Fixture schedulerFailure = new Fixture(frame -> { }, 1);
        when(schedulerFailure.scheduler().schedule(any(Runnable.class), anyLong(), eq(TimeUnit.NANOSECONDS)))
                .thenThrow(new RejectedExecutionException("scheduler stopped"))
                .thenAnswer(invocation -> mock(ScheduledFuture.class));
        assertThrows(CompletionException.class,
                () -> schedulerFailure.multiplexer().send(new Frame("schedule-failure"), Duration.ofSeconds(1)).join());
        assertFalse(schedulerFailure.multiplexer()
                .send(new Frame("slot-restored"), Duration.ofSeconds(1)).isCompletedExceptionally());
    }

    @Test
    void validatesDeadlineOverflowAndNullInboundFrames() {
        final Fixture fixture = new Fixture(frame -> { }, 1);
        assertThrows(NullPointerException.class, () -> fixture.multiplexer().completeInbound(null));
        final Clock upperBoundClock = Clock.fixed(Instant.MAX, ZoneId.of("UTC"));
        final StreamFrameMultiplexer<Frame> overflow = new StreamFrameMultiplexer<>(
                frame -> { }, 1, fixture.scheduler(), upperBoundClock, fixture.counter());
        assertThrows(IllegalArgumentException.class, () -> overflow.send(new Frame("overflow"), Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new InFlightCapacityException(0));
        assertThrows(IllegalArgumentException.class, () -> new FrameTimeoutException(" ", Duration.ofSeconds(1)));
        assertThrows(NullPointerException.class, () -> new FrameTimeoutException("id", null));
        assertThrows(IllegalArgumentException.class, () -> new FrameTimeoutException("id", Duration.ZERO));
    }

    @Test
    void handlesRemovalRacesAndADeadlineThatExpiresBeforeSchedulerReturns() {
        final Fixture selectorRace = new Fixture(frame -> { }, 1);
        final CompletableFuture<Frame> selected = selectorRace.multiplexer()
                .send(new Frame("selector-race"), Duration.ofSeconds(1));
        selectorRace.multiplexer().failMatchingInFlight(frame -> {
            selectorRace.multiplexer().completeInbound(frame);
            return true;
        }, new IllegalStateException("late session failure"));
        assertEquals("selector-race", selected.join().correlationId());

        final Fixture immediateTimeout = new Fixture(frame -> { }, 1);
        final ScheduledFuture<?> timeoutTask = mock(ScheduledFuture.class);
        when(immediateTimeout.scheduler().schedule(any(Runnable.class), anyLong(), eq(TimeUnit.NANOSECONDS)))
                .thenAnswer(invocation -> {
                    immediateTimeout.clock().advance(Duration.ofSeconds(1));
                    invocation.<Runnable>getArgument(0).run();
                    return timeoutTask;
                });
        final CompletableFuture<Frame> expired = immediateTimeout.multiplexer()
                .send(new Frame("scheduler-race"), Duration.ofSeconds(1));
        assertThrows(CompletionException.class, expired::join);
        verify(timeoutTask).cancel(false);
        verify(immediateTimeout.counter()).increment();
    }

    @Test
    void doesNotCountTimeoutWhenCallerAlreadyCompletedTheFuture() {
        final Fixture fixture = new Fixture(frame -> { }, 1);
        final CompletableFuture<Frame> response = fixture.multiplexer().send(new Frame("caller-completed"), Duration.ofSeconds(1));
        assertTrue(response.complete(new Frame("caller-result")));
        fixture.clock().advance(Duration.ofSeconds(1));
        fixture.expiration().get().run();
        verify(fixture.counter(), org.mockito.Mockito.never()).increment();
    }

    @Test
    void updatesSharedFrameMetricsForResponsesAndDeadlineExpiration() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        final GrpcTransportMetrics metrics = new GrpcTransportMetrics(registry, 100);
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final MutableClock clock = new MutableClock();
        final AtomicReference<Runnable> expiration = new AtomicReference<>();
        when(scheduler.schedule(any(Runnable.class), anyLong(), eq(TimeUnit.NANOSECONDS))).thenAnswer(invocation -> {
            expiration.set(invocation.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        final StreamFrameMultiplexer<Frame> multiplexer =
                new StreamFrameMultiplexer<>(frame -> { }, 1, scheduler, clock, null, metrics);

        final CompletableFuture<Frame> response = multiplexer.send(new Frame("completed"), Duration.ofSeconds(1));
        assertEquals(1.0, registry.get("grpc.transport.frames.active").tags("side", "client").gauge().value());
        assertTrue(multiplexer.completeInbound(new Frame("completed")));
        assertEquals("completed", response.join().correlationId());
        assertEquals(0.0, registry.get("grpc.transport.frames.active").tags("side", "client").gauge().value());

        final CompletableFuture<Frame> timedOut = multiplexer.send(new Frame("timed-out"), Duration.ofSeconds(1));
        clock.advance(Duration.ofSeconds(1));
        expiration.get().run();
        assertTrue(timedOut.isCompletedExceptionally());
        assertEquals(0.0, registry.get("grpc.transport.frames.active").tags("side", "client").gauge().value());
        assertEquals(1.0, registry.get("grpc.transport.frames.timeouts").tags("side", "client").counter().count());
        registry.close();
    }

    /** Immutable test frame exercising the transport-owned correlation contract. */
    private record Frame(String correlationId) implements CorrelatedMessage {
    }

    /** Manually advanced test clock used without wall-clock sleeps. */
    private static final class MutableClock extends Clock {
        private Instant current = Instant.parse("2026-01-01T00:00:00Z");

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
            return current;
        }

        private void advance(final Duration duration) {
            current = current.plus(duration);
        }
    }

    /** Holds deterministic dependencies for one multiplexer test. */
    private static final class Fixture {
        private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        private final MutableClock clock = new MutableClock();
        private final Counter counter = mock(Counter.class);
        private final AtomicReference<Runnable> expiration = new AtomicReference<>();
        private final StreamFrameMultiplexer<Frame> multiplexer;

        private Fixture(final Consumer<Frame> writer, final int capacity) {
            when(scheduler.schedule(any(Runnable.class), anyLong(), eq(TimeUnit.NANOSECONDS))).thenAnswer(invocation -> {
                expiration.set(invocation.getArgument(0));
                return mock(ScheduledFuture.class);
            });
            multiplexer = new StreamFrameMultiplexer<>(writer, capacity, scheduler, clock, counter);
        }

        private ScheduledExecutorService scheduler() {
            return scheduler;
        }

        private MutableClock clock() {
            return clock;
        }

        private Counter counter() {
            return counter;
        }

        private AtomicReference<Runnable> expiration() {
            return expiration;
        }

        private StreamFrameMultiplexer<Frame> multiplexer() {
            return multiplexer;
        }
    }
}