package com.workshop.inventory.server.grpc;

import com.workshop.grpc.inventory.proto.AllocateResponse;
import com.workshop.grpc.inventory.proto.ErrorDetail;
import com.workshop.grpc.inventory.proto.OrderCommand;
import com.workshop.grpc.inventory.proto.OrderEvent;
import com.workshop.grpc.inventory.proto.ReserveResponse;
import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import com.workshop.inventory.server.registration.ShardIdentity;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Processes independent reserve and allocate messages over a long-lived bidirectional RPC.
 */
@Component
public final class InventoryOrderStream {

    private final InventoryMutationDispatcher dispatcher;
    private final InventoryRpcMetrics metrics;
    private final ShardIdentity identity;

    /**
     * Creates the order stream adapter.
     *
     * @param dispatcher domain mutation dispatcher
     * @param metrics per-pod RPC metrics
     * @param identity registered shard identity
     */
    public InventoryOrderStream(
            final InventoryMutationDispatcher dispatcher,
            final InventoryRpcMetrics metrics,
            final ShardIdentity identity) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.identity = Objects.requireNonNull(identity, "identity must not be null");
    }

    /**
     * Opens a bidirectional order stream.
     *
     * @param responseObserver order event observer
     * @return request observer
     */
    public StreamObserver<OrderCommand> open(final StreamObserver<OrderEvent> responseObserver) {
        Objects.requireNonNull(responseObserver, "responseObserver must not be null");
        final InventoryStreamLifecycle lifecycle = new InventoryStreamLifecycle("StreamOrders", metrics);
        return new StreamObserver<>() {
            @Override
            public void onNext(final OrderCommand command) {
                if (!lifecycle.isTerminated()) {
                    responseObserver.onNext(orderEvent(command));
                }
            }

            @Override
            public void onError(final Throwable throwable) {
                lifecycle.finish(Status.fromThrowable(throwable).getCode());
            }

            @Override
            public void onCompleted() {
                if (lifecycle.finish(Status.Code.OK)) {
                    responseObserver.onCompleted();
                }
            }
        };
    }

    private OrderEvent orderEvent(final OrderCommand command) {
        final OrderEvent.Builder event = OrderEvent.newBuilder()
                .setCommandId(command.getCommandId())
                .setServedByPod(identity.instanceId());
        if (command.getCommandId().isBlank()) {
            event.setError(errorDetail(Status.INVALID_ARGUMENT.withDescription("command_id must not be blank")));
        } else if (command.getActionCase() == OrderCommand.ActionCase.RESERVE) {
            addReservation(event, command.getReserve());
        } else if (command.getActionCase() == OrderCommand.ActionCase.ALLOCATE) {
            addAllocation(event, command.getAllocate());
        } else {
            event.setError(errorDetail(
                    Status.INVALID_ARGUMENT.withDescription("order command action must be set")));
        }
        return event.build();
    }

    private void addReservation(final OrderEvent.Builder event, final com.workshop.grpc.inventory.proto.ReserveRequest request) {
        final InventoryCommandResult result = dispatcher.performMutation(
                "ReserveOrder",
                () -> dispatcher.reserve(request.getSku(), request.getQuantity(),
                        request.getIdempotencyKey(), request.getExpectedVersion()));
        if (result.status().isOk()) {
            event.setReserved(ReserveResponse.newBuilder()
                    .setProduct(result.product())
                    .setDeduplicated(result.deduplicated())
                    .build());
        } else {
            event.setError(errorDetail(result.status()));
        }
    }

    private void addAllocation(final OrderEvent.Builder event, final com.workshop.grpc.inventory.proto.AllocateRequest request) {
        final InventoryCommandResult result = dispatcher.performMutation(
                "AllocateOrder",
                () -> dispatcher.allocate(request.getSku(), request.getQuantity(),
                        request.getIdempotencyKey(), request.getExpectedVersion()));
        if (result.status().isOk()) {
            event.setAllocated(AllocateResponse.newBuilder()
                    .setProduct(result.product())
                    .setDeduplicated(result.deduplicated())
                    .build());
        } else {
            event.setError(errorDetail(result.status()));
        }
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    private ErrorDetail errorDetail(final Status status) {
        return ErrorDetail.newBuilder()
                .setGrpcStatusCode(status.getCode().value())
                .setMessage(Objects.toString(status.getDescription(), status.getCode().name()))
                .setServedByPod(identity.instanceId())
                .build();
    }
}