package com.workshop.transport.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Verifies admission closure, active request draining, bounded waits, and request exception cleanup. */
class RequestAdmissionTest {

    @Test
    void executesOperationsAndClosesAdmission() {
        final RequestAdmission admission = new RequestAdmission();
        assertEquals("value", admission.execute(() -> "value"));
        assertTrue(admission.awaitDrained(Duration.ZERO));
        admission.beginDrain();
        admission.beginDrain();
        assertThrows(RequestDrainingException.class, () -> admission.execute(() -> "rejected"));
        assertThrows(NullPointerException.class, () -> admission.execute(null));
        assertThrows(NullPointerException.class, () -> admission.awaitDrained(null));
        assertThrows(IllegalArgumentException.class, () -> admission.awaitDrained(Duration.ofNanos(-1)));
        assertTrue(admission.awaitDrained(Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new RequestAdmission().awaitDrained(Duration.ofSeconds(Long.MAX_VALUE)));
    }

    @Test
    void awaitsPreviouslyAdmittedWorkWithoutBlockingNewRequests() throws InterruptedException {
        final RequestAdmission admission = new RequestAdmission();
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final Thread operation = Thread.ofVirtual().start(() -> admission.execute(() -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        assertTrue(started.await(2, TimeUnit.SECONDS));
        admission.beginDrain();
        assertFalse(admission.awaitDrained(Duration.ofMillis(20)));
        release.countDown();
        operation.join();
        assertTrue(admission.awaitDrained(Duration.ofSeconds(1)));
    }

    @Test
    void preservesInterruptionWhileWaitingForAdmittedWork() throws InterruptedException {
        final RequestAdmission admission = new RequestAdmission();
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch started = new CountDownLatch(1);
        final Thread operation = Thread.ofVirtual().start(() -> admission.execute(() -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        assertTrue(started.await(2, TimeUnit.SECONDS));
        final CountDownLatch waiting = new CountDownLatch(1);
        final boolean[] interrupted = new boolean[1];
        final Thread waiter = Thread.ofVirtual().start(() -> {
            waiting.countDown();
            assertFalse(admission.awaitDrained(Duration.ofDays(1)));
            interrupted[0] = Thread.currentThread().isInterrupted();
        });
        assertTrue(waiting.await(2, TimeUnit.SECONDS));
        waiter.interrupt();
        waiter.join();
        assertTrue(interrupted[0]);
        release.countDown();
        operation.join();
    }

    @Test
    void tracksMultipleAdmittedOperationsUntilTheLastCompletes() throws InterruptedException {
        final RequestAdmission admission = new RequestAdmission();
        final CountDownLatch started = new CountDownLatch(2);
        final CountDownLatch releaseFirst = new CountDownLatch(1);
        final CountDownLatch releaseSecond = new CountDownLatch(1);
        final Thread first = Thread.ofVirtual().start(() -> waitFor(releaseFirst, started, admission));
        final Thread second = Thread.ofVirtual().start(() -> waitFor(releaseSecond, started, admission));
        assertTrue(started.await(2, TimeUnit.SECONDS));
        admission.beginDrain();
        releaseFirst.countDown();
        first.join();
        assertFalse(admission.awaitDrained(Duration.ZERO));
        releaseSecond.countDown();
        second.join();
        assertTrue(admission.awaitDrained(Duration.ZERO));
    }

    @Test
    void alwaysReleasesAdmissionAfterOperationFailure() {
        final RequestAdmission admission = new RequestAdmission();
        assertThrows(IllegalStateException.class, () -> admission.execute(() -> {
            throw new IllegalStateException("operation failed");
        }));
        admission.beginDrain();
        assertTrue(admission.awaitDrained(Duration.ZERO));
    }

    private static void waitFor(
            final CountDownLatch release, final CountDownLatch started, final RequestAdmission admission) {
        admission.execute(() -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            return null;
        });
    }
}