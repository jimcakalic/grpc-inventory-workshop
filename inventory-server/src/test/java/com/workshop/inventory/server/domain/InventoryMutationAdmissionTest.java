package com.workshop.inventory.server.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Verifies admission closure, bounded draining, and completion tracking for shard mutations. */
class InventoryMutationAdmissionTest {

    @Test
    void rejectsNewOperationsAfterDrainBegins() {
        final InventoryMutationAdmission admission = new InventoryMutationAdmission();
        admission.beginDrain();

        assertTrue(admission.awaitDrained(Duration.ZERO));
        assertThrows(InventoryShardDrainingException.class, () -> admission.execute(() -> "not admitted"));
        assertThrows(NullPointerException.class, () -> admission.execute(null));
        assertThrows(NullPointerException.class, () -> admission.awaitDrained(null));
        assertThrows(IllegalArgumentException.class, () -> admission.awaitDrained(Duration.ofNanos(-1)));
    }

    @Test
    void waitsForAdmittedWorkAndReturnsFalseWhenTheBoundExpires() throws InterruptedException {
        final InventoryMutationAdmission admission = new InventoryMutationAdmission();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicReference<String> result = new AtomicReference<>();
        final Thread mutation = Thread.ofVirtual().start(() -> result.set(admission.execute(() -> {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
            return "committed";
        })));
        assertTrue(entered.await(2, TimeUnit.SECONDS));

        admission.beginDrain();
        assertFalse(admission.awaitDrained(Duration.ZERO));
        final InventoryShardDrainingException rejected = assertThrows(
                InventoryShardDrainingException.class, () -> admission.execute(() -> "rejected"));
        assertNotNull(rejected.getCause());
        release.countDown();
        assertTrue(admission.awaitDrained(Duration.ofSeconds(2)));
        mutation.join();
        assertEquals("committed", result.get());
    }

    @Test
    void interruptedWaitRestoresTheInterruptFlag() throws InterruptedException {
        final InventoryMutationAdmission admission = new InventoryMutationAdmission();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final Thread mutation = Thread.ofVirtual().start(() -> admission.execute(() -> {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        assertTrue(entered.await(2, TimeUnit.SECONDS));
        admission.beginDrain();
        Thread.currentThread().interrupt();
        try {
            assertFalse(admission.awaitDrained(Duration.ofSeconds(1)));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
            release.countDown();
            mutation.join();
        }
        assertTrue(admission.awaitDrained(Duration.ofSeconds(2)));
    }
}