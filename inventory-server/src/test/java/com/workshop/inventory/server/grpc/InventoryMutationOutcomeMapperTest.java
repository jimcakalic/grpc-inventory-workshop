package com.workshop.inventory.server.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.workshop.grpc.inventory.proto.ProductRecord;
import com.workshop.inventory.server.domain.InventoryMutationOutcome;
import com.workshop.inventory.server.domain.InventorySnapshot;
import com.workshop.inventory.server.registration.ShardIdentity;
import io.grpc.Status;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class InventoryMutationOutcomeMapperTest {

    @Test
    void mapsEveryMutationOutcomeToStatusAndProductMementos() {
        final InventoryProductMapper productMapper = new InventoryProductMapper(
                new ShardIdentity("inventory-1", "inventory", 1, 3, "localhost", 9091));
        final InventoryMutationOutcomeMapper mapper = new InventoryMutationOutcomeMapper(productMapper);
        final InventorySnapshot snapshot = new InventorySnapshot("SKU-1", "Widget", 4, 1, 2, 8L, Instant.EPOCH);

        final InventoryCommandResult applied = mapper.map(new InventoryMutationOutcome.Applied(snapshot));
        assertEquals(Status.Code.OK, applied.status().getCode());
        assertEquals("inventory-1", applied.product().getServedByPod());
        assertFalse(applied.deduplicated());

        final InventoryCommandResult duplicate = mapper.map(new InventoryMutationOutcome.Duplicate(snapshot));
        assertTrue(duplicate.deduplicated());
        assertEquals(1, duplicate.product().getReserved());

        assertEquals(Status.Code.FAILED_PRECONDITION,
                mapper.map(new InventoryMutationOutcome.InsufficientStock("SKU-1", 1, 2)).status().getCode());
        assertEquals(Status.Code.FAILED_PRECONDITION,
                mapper.map(new InventoryMutationOutcome.InsufficientReservation("SKU-1", 1, 2)).status().getCode());
        assertEquals(Status.Code.ABORTED,
                mapper.map(new InventoryMutationOutcome.VersionConflict("SKU-1", 2, 8)).status().getCode());
        assertEquals(Status.Code.ALREADY_EXISTS,
                mapper.map(new InventoryMutationOutcome.ProductAlreadyExists("SKU-1")).status().getCode());
        assertEquals(Status.Code.NOT_FOUND,
                mapper.map(new InventoryMutationOutcome.ProductNotFound("SKU-1")).status().getCode());
    }

    @Test
    void rejectsInvalidBoundaryResultsAndDependencies() {
        assertThrows(NullPointerException.class, () -> new InventoryProductMapper(null));
        assertThrows(NullPointerException.class, () -> new InventoryMutationOutcomeMapper(null));
        assertThrows(NullPointerException.class, () -> new InventoryCommandResult(null, null, false));
        assertThrows(IllegalArgumentException.class, () -> new InventoryCommandResult(Status.OK, null, false));
        assertThrows(
                IllegalArgumentException.class,
                () -> new InventoryCommandResult(Status.NOT_FOUND, ProductRecord.getDefaultInstance(), false));
        assertThrows(IllegalArgumentException.class, () -> new InventoryCommandResult(Status.NOT_FOUND, null, true));
        final InventoryProductMapper productMapper = new InventoryProductMapper(
                new ShardIdentity("inventory-0", "inventory", 0, 3, "localhost", 9091));
        assertThrows(NullPointerException.class, () -> productMapper.map(null));
        assertThrows(NullPointerException.class, () -> new InventoryMutationOutcomeMapper(productMapper).map(null));
    }
}