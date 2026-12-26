package com.workshop.inventory.server.grpc;

import com.workshop.grpc.inventory.proto.AllocateRequest;
import com.workshop.grpc.inventory.proto.AllocateResponse;
import com.workshop.grpc.inventory.proto.ErrorDetail;
import com.workshop.grpc.inventory.proto.ReserveRequest;
import com.workshop.grpc.inventory.proto.ReserveResponse;
import com.workshop.grpc.inventory.proto.StreamFrame;
import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import com.workshop.inventory.server.registration.ShardIdentity;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Handles correlated unary reserve and allocate frames on a persistent bidirectional channel stream.
 */
@Component
public final class InventoryMultiplexedStream {

    private final InventoryMutationDispatcher dispatcher;
    private final InventoryRpcMetrics metrics;
    private final ShardIdentity identity;

    /**
     * Creates the multiplexed session adapter.
     *
     * @param dispatcher domain command dispatcher
     * @param metrics per-pod RPC metrics
     * @param identity registered shard identity
     */
    public InventoryMultiplexedStream(
            final InventoryMutationDispatcher dispatcher,
            final InventoryRpcMetrics metrics,
            final ShardIdentity identity) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.identity = Objects.requireNonNull(identity, "identity must not be null");
    }

    /**
     * Opens one persistent multiplexed session.
     *
     * @param responseObserver response frame observer
     * @return inbound frame observer
     */
    public StreamObserver<StreamFrame> open(final StreamObserver<StreamFrame> responseObserver) {
        Objects.requireNonNull(responseObserver, "responseObserver must not be null");
        final InventoryStreamLifecycle lifecycle = new InventoryStreamLifecycle("MultiplexedSession", metrics);
        return new StreamObserver<>() {
            @Override
            public void onNext(final StreamFrame frame) {
                if (!lifecycle.isTerminated()) {
                    responseObserver.onNext(frameResponse(frame));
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

    private StreamFrame frameResponse(final StreamFrame frame) {
        final InventoryRpcMetrics.Measurement measurement = metrics.begin("MultiplexedCommand", false);
        final StreamFrame.Builder response = StreamFrame.newBuilder().setCorrelationId(frame.getCorrelationId());
        final Status validation = validateFrame(frame);
        Status.Code statusCode = validation.getCode();
        if (validation.isOk()) {
            statusCode = addMutationResponse(frame, response);
        } else {
            response.setErrorDetail(errorDetail(validation));
        }
        metrics.finish(measurement, statusCode);
        return response.build();
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    private Status.Code addMutationResponse(final StreamFrame frame, final StreamFrame.Builder response) {
        final Status.Code statusCode;
        switch (frame.getPayloadCase()) {
            case RESERVE_REQUEST -> {
                final InventoryCommandResult result = reserve(frame.getReserveRequest());
                final Status resultStatus = result.status();
                statusCode = resultStatus.getCode();
                if (resultStatus.isOk()) {
                    response.setReserveResponse(ReserveResponse.newBuilder()
                            .setProduct(result.product())
                            .setDeduplicated(result.deduplicated())
                            .build());
                } else {
                    response.setErrorDetail(errorDetail(resultStatus));
                }
            }
            case ALLOCATE_REQUEST -> {
                final InventoryCommandResult result = allocate(frame.getAllocateRequest());
                final Status resultStatus = result.status();
                statusCode = resultStatus.getCode();
                if (resultStatus.isOk()) {
                    response.setAllocateResponse(AllocateResponse.newBuilder()
                            .setProduct(result.product())
                            .setDeduplicated(result.deduplicated())
                            .build());
                } else {
                    response.setErrorDetail(errorDetail(resultStatus));
                }
            }
            default -> {
                statusCode = Status.Code.INVALID_ARGUMENT;
                response.setErrorDetail(errorDetail(
                        Status.INVALID_ARGUMENT.withDescription("frame must contain a reserve or allocate request")));
            }
        }
        return statusCode;
    }

    private Status validateFrame(final StreamFrame frame) {
        final Status status;
        if (frame.getCorrelationId().isBlank()) {
            status = Status.INVALID_ARGUMENT.withDescription("correlation_id must not be blank");
        } else if (frame.getDeadlineEpochMs() > 0 && System.currentTimeMillis() > frame.getDeadlineEpochMs()) {
            status = Status.DEADLINE_EXCEEDED.withDescription("stream frame deadline has expired");
        } else if (hasMismatchedTarget(frame)) {
            status = Status.INVALID_ARGUMENT.withDescription("target_sku does not match request SKU");
        } else {
            status = Status.OK;
        }
        return status;
    }

    private boolean hasMismatchedTarget(final StreamFrame frame) {
        final boolean mismatch;
        if (frame.getTargetSku().isBlank()) {
            mismatch = false;
        } else if (frame.getPayloadCase() == StreamFrame.PayloadCase.RESERVE_REQUEST) {
            mismatch = !frame.getTargetSku().equals(frame.getReserveRequest().getSku());
        } else if (frame.getPayloadCase() == StreamFrame.PayloadCase.ALLOCATE_REQUEST) {
            mismatch = !frame.getTargetSku().equals(frame.getAllocateRequest().getSku());
        } else {
            mismatch = false;
        }
        return mismatch;
    }

    private InventoryCommandResult reserve(final ReserveRequest request) {
        return dispatcher.performMutation(
                "MultiplexedReserve",
                () -> dispatcher.reserve(request.getSku(), request.getQuantity(),
                        request.getIdempotencyKey(), request.getExpectedVersion()),
                false);
    }

    private InventoryCommandResult allocate(final AllocateRequest request) {
        return dispatcher.performMutation(
                "MultiplexedAllocate",
                () -> dispatcher.allocate(request.getSku(), request.getQuantity(),
                        request.getIdempotencyKey(), request.getExpectedVersion()),
                false);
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