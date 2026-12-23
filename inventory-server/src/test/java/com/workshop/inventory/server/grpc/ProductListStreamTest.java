package com.workshop.inventory.server.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.workshop.grpc.inventory.proto.ProductRecord;
import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import io.grpc.stub.ServerCallStreamObserver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ProductListStreamTest {

    @Test
    void drainsReadyProductsAndIgnoresReentrantReadyNotifications() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        final InventoryRpcMetrics metrics = new InventoryRpcMetrics(registry, "inventory-0");
        final ServerCallStreamObserver<ProductRecord> observer = mock(ServerCallStreamObserver.class);
        final AtomicReference<Runnable> readyHandler = new AtomicReference<>();
        doAnswer(invocation -> {
            readyHandler.set(invocation.getArgument(0));
            return null;
        }).when(observer).setOnReadyHandler(any(Runnable.class));
        doAnswer(invocation -> {
            readyHandler.get().run();
            return null;
        }).when(observer).onNext(any(ProductRecord.class));
        when(observer.isReady()).thenReturn(true);
        final ProductListStream stream = new ProductListStream(observer, List.of(product("SKU-1"), product("SKU-2")), metrics);

        stream.start();

        verify(observer, times(2)).onNext(any(ProductRecord.class));
        verify(observer).onCompleted();
        assertEquals(0.0, registry.get("workshop.inventory.grpc.active.streams").gauge().value());
    }

    @Test
    void handlesCancellationEmptyResultsAndTransportWriteFailures() {
        final SimpleMeterRegistry registry = new SimpleMeterRegistry();
        final InventoryRpcMetrics metrics = new InventoryRpcMetrics(registry, "inventory-0");
        final ServerCallStreamObserver<ProductRecord> cancelledObserver = mock(ServerCallStreamObserver.class);
        final AtomicReference<Runnable> cancelHandler = new AtomicReference<>();
        final AtomicReference<Runnable> readyHandler = new AtomicReference<>();
        doAnswer(invocation -> {
            cancelHandler.set(invocation.getArgument(0));
            return null;
        }).when(cancelledObserver).setOnCancelHandler(any(Runnable.class));
        doAnswer(invocation -> {
            readyHandler.set(invocation.getArgument(0));
            return null;
        }).when(cancelledObserver).setOnReadyHandler(any(Runnable.class));
        when(cancelledObserver.isReady()).thenReturn(false);
        final ProductListStream cancelled = new ProductListStream(
                cancelledObserver, List.of(product("SKU-3")), metrics);
        cancelled.start();
        cancelHandler.get().run();
        readyHandler.get().run();
        verify(cancelledObserver, never()).onCompleted();

        final ServerCallStreamObserver<ProductRecord> emptyObserver = mock(ServerCallStreamObserver.class);
        when(emptyObserver.isReady()).thenReturn(false);
        new ProductListStream(emptyObserver, List.of(), metrics).start();
        verify(emptyObserver).onCompleted();

        final ServerCallStreamObserver<ProductRecord> brokenObserver = mock(ServerCallStreamObserver.class);
        when(brokenObserver.isReady()).thenReturn(true);
        doThrow(new IllegalStateException("response channel closed"))
                .when(brokenObserver).onNext(any(ProductRecord.class));
        new ProductListStream(brokenObserver, List.of(product("SKU-4")), metrics).start();
        verify(brokenObserver, never()).onCompleted();
        assertEquals(0.0, registry.get("workshop.inventory.grpc.active.streams").gauge().value());
    }

    @Test
    void requiresTransportObserverProductListAndMetrics() {
        final InventoryRpcMetrics metrics = new InventoryRpcMetrics(new SimpleMeterRegistry(), "inventory-0");
        assertThrows(NullPointerException.class, () -> new ProductListStream(null, List.of(), metrics));
        assertThrows(NullPointerException.class, () -> new ProductListStream(
                mock(ServerCallStreamObserver.class), null, metrics));
        assertThrows(NullPointerException.class, () -> new ProductListStream(
                mock(ServerCallStreamObserver.class), List.of(), null));
    }

    private static ProductRecord product(final String sku) {
        return ProductRecord.newBuilder().setSku(sku).setName("Widget").setVersion(1L).build();
    }
}