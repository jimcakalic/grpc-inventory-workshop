package com.workshop.inventory.server.grpc;

import com.workshop.grpc.inventory.proto.ReplenishItem;
import com.workshop.grpc.inventory.proto.ReplenishSummary;
import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import com.workshop.inventory.server.registration.ShardIdentity;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Owns client-streamed replenishment commands and emits a single batch summary on half-close.
 */
@Component
public final class InventoryReplenishmentStream {

    private final InventoryMutationDispatcher dispatcher;
    private final InventoryRpcMetrics metrics;
    private final ShardIdentity identity;

    /**
     * Creates the replenishment stream adapter.
     *
     * @param dispatcher domain command dispatcher
     * @param metrics per-pod RPC metrics
     * @param identity registered shard identity
     */
    public InventoryReplenishmentStream(
            final InventoryMutationDispatcher dispatcher,
            final InventoryRpcMetrics metrics,
            final ShardIdentity identity) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.identity = Objects.requireNonNull(identity, "identity must not be null");
    }

    /**
     * Opens a client-streaming replenishment call.
     *
     * @param responseObserver batch summary observer
     * @return request stream observer
     */
    public StreamObserver<ReplenishItem> open(final StreamObserver<ReplenishSummary> responseObserver) {
        Objects.requireNonNull(responseObserver, "responseObserver must not be null");
        final InventoryStreamLifecycle lifecycle = new InventoryStreamLifecycle("Replenish", metrics);
        final AtomicInteger processedItems = new AtomicInteger();
        final AtomicInteger unitsAdded = new AtomicInteger();
        return new StreamObserver<>() {
            @Override
            public void onNext(final ReplenishItem item) {
                if (!lifecycle.isTerminated()) {
                    final InventoryCommandResult result = dispatcher.performMutation(
                            "ReplenishItem",
                            () -> dispatcher.replenish(
                                    item.getIdempotencyKey(), item.getSku(), item.getQuantity()));
                    if (result.status().isOk()) {
                        processedItems.incrementAndGet();
                        if (!result.deduplicated()) {
                            addUnits(item.getQuantity(), unitsAdded, lifecycle, responseObserver);
                        }
                    } else {
                        lifecycle.finish(result.status().getCode());
                        responseObserver.onError(result.status().asRuntimeException());
                    }
                }
            }

            @Override
            public void onError(final Throwable throwable) {
                lifecycle.finish(Status.fromThrowable(throwable).getCode());
            }

            @Override
            public void onCompleted() {
                if (lifecycle.finish(Status.Code.OK)) {
                    responseObserver.onNext(ReplenishSummary.newBuilder()
                            .setItemsProcessed(processedItems.get())
                            .setTotalUnitsAdded(unitsAdded.get())
                            .setServedByPod(identity.instanceId())
                            .build());
                    responseObserver.onCompleted();
                }
            }
        };
    }


    private void addUnits(
            final int itemQuantity,
            final AtomicInteger unitsAdded,
            final InventoryStreamLifecycle lifecycle,
            final StreamObserver<ReplenishSummary> responseObserver) {
        try {
            unitsAdded.updateAndGet(current -> Math.addExact(current, itemQuantity));
        } catch (ArithmeticException exception) {
            if (lifecycle.finish(Status.Code.OUT_OF_RANGE)) {
                responseObserver.onError(Status.OUT_OF_RANGE.withDescription("replenish unit total overflowed")
                        .asRuntimeException());
            }
        }
    }
}