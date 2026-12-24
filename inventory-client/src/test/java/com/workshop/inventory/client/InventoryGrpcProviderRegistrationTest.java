package com.workshop.inventory.client;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import io.grpc.ManagedChannel;
import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import org.junit.jupiter.api.Test;

class InventoryGrpcProviderRegistrationTest {

    @Test
    void registersAndDeregistersCustomProvidersIdempotently() {
        final InventoryGrpcProviderRegistration registration = new InventoryGrpcProviderRegistration(
                mock(ManagedChannel.class), mock(ScheduledExecutorService.class), createBackoffFactory());

        registration.register();
        registration.register();
        registration.deregister();
        registration.deregister();
    }

    @Test
    void requiresExternallyManagedResources() {
        assertThrows(NullPointerException.class,
                () -> new InventoryGrpcProviderRegistration(
                        null, mock(ScheduledExecutorService.class), createBackoffFactory()));
        assertThrows(NullPointerException.class,
                () -> new InventoryGrpcProviderRegistration(
                        mock(ManagedChannel.class), null, createBackoffFactory()));
        assertThrows(NullPointerException.class,
                () -> new InventoryGrpcProviderRegistration(
                        mock(ManagedChannel.class), mock(ScheduledExecutorService.class), null));
    }

    private ReconnectBackoffFactory createBackoffFactory() {
        return new ReconnectBackoffFactory(Duration.ofSeconds(1), Duration.ofSeconds(30), 0.2, 8);
    }
}