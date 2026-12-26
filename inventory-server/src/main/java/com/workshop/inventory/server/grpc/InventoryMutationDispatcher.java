package com.workshop.inventory.server.grpc;

import com.workshop.grpc.inventory.proto.ProductRecord;
import com.workshop.inventory.server.domain.InventoryMutationOutcome;
import com.workshop.inventory.server.domain.InventoryMutationAdmission;
import com.workshop.inventory.server.domain.InventoryShardDrainingException;
import com.workshop.inventory.server.domain.InventoryStore;
import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Coordinates domain commands, protobuf mapping, and unary observer completion.
 */
@Component
public final class InventoryMutationDispatcher {

    private final InventoryStore store;
    private final InventoryProductMapper productMapper;
    private final InventoryMutationOutcomeMapper outcomeMapper;
    private final InventoryRpcMetrics metrics;
    private final InventoryMutationAdmission admission;

    /**
     * Creates the command dispatcher with explicit domain, mapping, and metrics collaborators.
     *
     * @param store inventory domain store
     * @param productMapper protobuf product mapper
     * @param outcomeMapper operation status mapper
     * @param metrics per-pod RPC metrics
     */
    public InventoryMutationDispatcher(
            final InventoryStore store,
            final InventoryProductMapper productMapper,
            final InventoryMutationOutcomeMapper outcomeMapper,
            final InventoryRpcMetrics metrics) {
        this(store, productMapper, outcomeMapper, metrics, new InventoryMutationAdmission());
    }

    /**
     * Creates the command dispatcher with the shard-wide mutation admission gate.
     *
     * @param store inventory domain store
     * @param productMapper protobuf product mapper
     * @param outcomeMapper operation status mapper
     * @param metrics per-pod RPC metrics
     * @param admission shared shutdown admission state
     */
    @Autowired
    public InventoryMutationDispatcher(
            final InventoryStore store,
            final InventoryProductMapper productMapper,
            final InventoryMutationOutcomeMapper outcomeMapper,
            final InventoryRpcMetrics metrics,
            final InventoryMutationAdmission admission) {
        this.store = Objects.requireNonNull(store, "store must not be null");
        this.productMapper = Objects.requireNonNull(productMapper, "productMapper must not be null");
        this.outcomeMapper = Objects.requireNonNull(outcomeMapper, "outcomeMapper must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.admission = Objects.requireNonNull(admission, "admission must not be null");
    }

    /**
     * Performs a unary mutation and completes its response observer exactly once.
     *
     * @param rpcName RPC operation name for metrics
     * @param operation domain mutation
     * @param responseFactory protobuf response builder
     * @param responseObserver unary response observer
     * @param <T> protobuf response type
     */
    public <T> void respondUnary(
            final String rpcName,
            final Supplier<InventoryMutationOutcome> operation,
            final Function<InventoryCommandResult, T> responseFactory,
            final StreamObserver<T> responseObserver) {
        final InventoryCommandResult result = performMutation(rpcName, operation);
        if (result.status().isOk()) {
            responseObserver.onNext(responseFactory.apply(result));
            responseObserver.onCompleted();
        } else {
            responseObserver.onError(result.status().asRuntimeException());
        }
    }

    /**
     * Runs and maps one domain mutation while recording latency, status, and duplicate retries.
     *
     * @param rpcName command metric dimension
     * @param operation domain mutation
     * @return successful product or status-only rejection
     */
    public InventoryCommandResult performMutation(
            final String rpcName,
            final Supplier<InventoryMutationOutcome> operation) {
        return performMutation(rpcName, operation, true);
    }

    /**
     * Runs one command while allowing a containing multiplexed frame to own failure-rate accounting.
     *
     * @param rpcName command metric dimension
     * @param operation domain mutation
     * @param countFailure true when this command owns ABORTED/UNAVAILABLE failure counting
     * @return successful product or status-only rejection
     */
    public InventoryCommandResult performMutation(
            final String rpcName,
            final Supplier<InventoryMutationOutcome> operation,
            final boolean countFailure) {
        final InventoryRpcMetrics.Measurement measurement = metrics.begin(rpcName, false);
        InventoryCommandResult result = null;
        Status failure = null;
        try {
            result = outcomeMapper.map(operation.get());
        } catch (InventoryShardDrainingException exception) {
            failure = Status.UNAVAILABLE.withDescription(exception.getMessage());
        } catch (IllegalArgumentException exception) {
            failure = Status.INVALID_ARGUMENT.withDescription(exception.getMessage());
        } catch (IllegalStateException | ArithmeticException exception) {
            failure = Status.INTERNAL.withDescription("Inventory mutation could not be completed").withCause(exception);
        }
        if (result != null) {
            metrics.finish(measurement, result.status().getCode(), countFailure);
            if (result.deduplicated()) {
                metrics.recordRetry();
            }
        } else {
            metrics.finish(measurement, failure.getCode(), countFailure);
            result = new InventoryCommandResult(failure, null, false);
        }
        return result;
    }

    /**
     * Lists local product records using the protobuf boundary mapper.
     *
     * @param prefix SKU prefix filter
     * @return immutable protobuf product snapshots
     */
    public List<ProductRecord> listProducts(final String prefix) {
        return store.list(prefix).stream().map(productMapper::map).toList();
    }

    /**
     * Applies one idempotent replenishment event for a client-streaming request.
     *
     * @param idempotencyKey retry key
     * @param sku product identifier
     * @param quantity positive unit count
     * @return applied or replayed domain outcome
     */
    public InventoryMutationOutcome replenish(final String idempotencyKey, final String sku, final int quantity) {
        return admission.execute(() -> store.replenish(idempotencyKey, sku, quantity));
    }

    /**
     * Creates a named product using the caller's retry key.
     *
     * @param idempotencyKey retry key
     * @param sku product identifier
     * @param name display name
     * @param initialQuantity opening available units
     * @return create outcome
     */
    public InventoryMutationOutcome createProduct(
            final String idempotencyKey,
            final String sku,
            final String name,
            final int initialQuantity) {
        return admission.execute(() -> store.createProduct(idempotencyKey, sku, name, initialQuantity));
    }

    /**
     * Releases reserved units using the caller's version expectation.
     *
     * @param sku product identifier
     * @param quantity positive unit count
     * @param idempotencyKey retry key
     * @param expectedVersion expected version or zero when absent
     * @return release outcome
     */
    public InventoryMutationOutcome release(
            final String sku,
            final int quantity,
            final String idempotencyKey,
            final long expectedVersion) {
        return admission.execute(() -> store.release(sku, quantity, idempotencyKey, expectedVersion));
    }

    /**
     * Reserves available units while applying the caller's optimistic version check.
     *
     * @param sku product identifier
     * @param quantity positive unit count
     * @param idempotencyKey retry key
     * @param expectedVersion expected version or zero when absent
     * @return reservation outcome
     */
    public InventoryMutationOutcome reserve(
            final String sku,
            final int quantity,
            final String idempotencyKey,
            final long expectedVersion) {
        return admission.execute(() -> store.reserve(sku, quantity, idempotencyKey, expectedVersion));
    }

    /**
     * Moves available units into allocated stock.
     *
     * @param sku product identifier
     * @param quantity positive unit count
     * @param idempotencyKey retry key
     * @param expectedVersion expected version or zero when absent
     * @return allocation outcome
     */
    public InventoryMutationOutcome allocate(
            final String sku,
            final int quantity,
            final String idempotencyKey,
            final long expectedVersion) {
        return admission.execute(() -> store.allocate(sku, quantity, idempotencyKey, expectedVersion));
    }
}