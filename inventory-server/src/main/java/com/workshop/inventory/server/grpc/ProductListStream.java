package com.workshop.inventory.server.grpc;

import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import com.workshop.grpc.inventory.proto.ProductRecord;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Drains a product list only while the gRPC transport reports readiness and accounts for cancellation.
 */
public final class ProductListStream {

    private final ServerCallStreamObserver<ProductRecord> observer;
    private final List<ProductRecord> products;
    private final InventoryRpcMetrics metrics;
    private final InventoryRpcMetrics.Measurement measurement;
    private final AtomicInteger nextProduct;
    private final AtomicBoolean terminated;
    private final AtomicBoolean draining;

    /**
     * Creates a backpressure-aware product response stream.
     *
     * @param observer gRPC server response observer
     * @param products immutable response mementos
     * @param metrics metrics recorder
     */
    public ProductListStream(
            final ServerCallStreamObserver<ProductRecord> observer,
            final List<ProductRecord> products,
            final InventoryRpcMetrics metrics) {
        this.observer = Objects.requireNonNull(observer, "observer must not be null");
        this.products = List.copyOf(Objects.requireNonNull(products, "products must not be null"));
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.measurement = metrics.begin("ListProducts", true);
        this.nextProduct = new AtomicInteger();
        this.terminated = new AtomicBoolean();
        this.draining = new AtomicBoolean();
    }

    /**
     * Installs readiness and cancellation callbacks, then emits currently permitted records.
     */
    public void start() {
        observer.setOnReadyHandler(this::drain);
        observer.setOnCancelHandler(() -> finish(Status.Code.CANCELLED, false));
        drain();
    }

    private void drain() {
        if (draining.compareAndSet(false, true)) {
            try {
                while (!terminated.get() && observer.isReady() && nextProduct.get() < products.size()) {
                    observer.onNext(products.get(nextProduct.getAndIncrement()));
                }
                if (nextProduct.get() >= products.size()) {
                    finish(Status.Code.OK, true);
                }
            } catch (IllegalStateException | IllegalArgumentException exception) {
                finish(Status.fromThrowable(exception).getCode(), false);
            } finally {
                draining.set(false);
            }
        }
    }

    private void finish(final Status.Code status, final boolean completeResponse) {
        if (terminated.compareAndSet(false, true)) {
            metrics.finish(measurement, status);
            if (completeResponse) {
                observer.onCompleted();
            }
        }
    }
}