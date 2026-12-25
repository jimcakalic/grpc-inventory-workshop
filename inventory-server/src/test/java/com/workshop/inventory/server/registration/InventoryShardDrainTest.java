package com.workshop.inventory.server.registration;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.workshop.inventory.server.domain.InventoryMutationAdmission;
import com.workshop.inventory.server.domain.InventoryShardDrainingException;
import com.workshop.inventory.server.domain.InventoryStore;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Verifies that shard draining closes mutations, remains bounded, and still flushes the store. */
class InventoryShardDrainTest {

    @Test
    void closesAdmissionAndFlushesWhenAllMutationsHaveCompleted() {
        final InventoryMutationAdmission admission = new InventoryMutationAdmission();
        final InventoryStore store = mock(InventoryStore.class);
        final InventoryShardDrain drain = new InventoryShardDrain(admission, store, identity(), 500L);

        drain.prepareForDeregistration();

        assertThrows(InventoryShardDrainingException.class, () -> admission.execute(() -> "rejected"));
        verify(store).flush();
    }

    @Test
    void flushesEvenWhenTheMutationDrainWindowExpires() throws InterruptedException {
        final InventoryMutationAdmission admission = new InventoryMutationAdmission();
        final InventoryStore store = mock(InventoryStore.class);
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

        new InventoryShardDrain(admission, store, identity(), 1L).prepareForDeregistration();

        verify(store).flush();
        release.countDown();
        mutation.join();
    }

    @Test
    void logsAndContainsPersistenceFailureWhileClosingMutationAdmission() {
        final InventoryMutationAdmission admission = new InventoryMutationAdmission();
        final InventoryStore store = mock(InventoryStore.class);
        doThrow(new IllegalStateException("disk unavailable")).when(store).flush();

        try (DrainErrorLogCapture logs = new DrainErrorLogCapture()) {
            new InventoryShardDrain(admission, store, identity(), 500L).prepareForDeregistration();

            verify(store).flush();
            assertThrows(InventoryShardDrainingException.class, () -> admission.execute(() -> "rejected"));
            assertTrue(logs.recordsFailure(
                    "Unable to flush inventory state for shard 'inventory-drain-test' during shutdown",
                    "java.lang.IllegalStateException: disk unavailable"));
        }
    }

    @Test
    void rejectsInvalidDrainDependenciesAndWaitLimits() {
        final InventoryMutationAdmission admission = new InventoryMutationAdmission();
        final InventoryStore store = mock(InventoryStore.class);
        final ShardIdentity identity = identity();
        assertThrows(NullPointerException.class, () -> new InventoryShardDrain(null, store, identity, 1));
        assertThrows(NullPointerException.class, () -> new InventoryShardDrain(admission, null, identity, 1));
        assertThrows(NullPointerException.class, () -> new InventoryShardDrain(admission, store, null, 1));
        assertThrows(IllegalArgumentException.class, () -> new InventoryShardDrain(admission, store, identity, 0));
    }

    private ShardIdentity identity() {
        return new ShardIdentity("inventory-drain-test", "inventory", 0, 3, "localhost", 9091);
    }
}