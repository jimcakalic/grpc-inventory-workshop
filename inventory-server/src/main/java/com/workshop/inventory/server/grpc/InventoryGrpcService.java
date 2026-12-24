package com.workshop.inventory.server.grpc;

import com.workshop.grpc.inventory.proto.CreateProductRequest;
import com.workshop.grpc.inventory.proto.CreateProductResponse;
import com.workshop.grpc.inventory.proto.InventoryServiceGrpc;
import com.workshop.grpc.inventory.proto.ListProductsRequest;
import com.workshop.grpc.inventory.proto.OrderCommand;
import com.workshop.grpc.inventory.proto.OrderEvent;
import com.workshop.grpc.inventory.proto.ProductRecord;
import com.workshop.grpc.inventory.proto.ReleaseRequest;
import com.workshop.grpc.inventory.proto.ReleaseResponse;
import com.workshop.grpc.inventory.proto.ReplenishItem;
import com.workshop.grpc.inventory.proto.ReplenishSummary;
import com.workshop.grpc.inventory.proto.StreamFrame;
import com.workshop.inventory.server.observability.InventoryRpcMetrics;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;

/**
 * Adapts all unary, server-streaming, client-streaming, and bidirectional inventory RPCs to domain actions.
 *
 * <p>This stateless adapter is safe for concurrent RPCs. Generated stream callbacks are serialized by gRPC per call;
 * each stream keeps its own accounting and reports terminal status exactly once. The class remains proxyable so
 * Spring AOP can apply the configured Chaos Monkey service watcher before gRPC binds it.</p>
 */
@Service
public class InventoryGrpcService extends InventoryServiceGrpc.InventoryServiceImplBase {

    private final InventoryMutationDispatcher dispatcher;
    private final InventoryRpcMetrics metrics;
    private final InventoryReplenishmentStream replenisher;
    private final InventoryOrderStream orderStream;
    private final InventoryMultiplexedStream multiplexedStream;

    /**
     * Creates the inventory RPC adapter with explicit domain and protobuf collaborators.
     *
     * @param dispatcher domain command and protobuf response dispatcher
     * @param metrics per-pod RPC metrics
     * @param replenisher client-streaming adapter
     * @param orderStream native bidi adapter
     * @param multiplexedStream correlated bidi adapter
     */
    public InventoryGrpcService(
            final InventoryMutationDispatcher dispatcher,
            final InventoryRpcMetrics metrics,
            final InventoryReplenishmentStream replenisher,
            final InventoryOrderStream orderStream,
            final InventoryMultiplexedStream multiplexedStream) {
        super();
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.replenisher = Objects.requireNonNull(replenisher, "replenisher must not be null");
        this.orderStream = Objects.requireNonNull(orderStream, "orderStream must not be null");
        this.multiplexedStream = Objects.requireNonNull(multiplexedStream, "multiplexedStream must not be null");
    }

    /**
     * Creates a product using the request's retry key.
     *
     * @param request product creation command
     * @param responseObserver unary response observer
     */
    @Override
    public void createProduct(
            final CreateProductRequest request,
            final StreamObserver<CreateProductResponse> responseObserver) {
        dispatcher.respondUnary(
                "CreateProduct",
                () -> dispatcher.createProduct(
                        request.getIdempotencyKey(), request.getSku(), request.getName(), request.getInitialQuantity()),
                result -> CreateProductResponse.newBuilder()
                        .setProduct(result.product())
                        .setDeduplicated(result.deduplicated())
                        .build(),
                responseObserver);
    }

    /**
     * Releases a reservation and returns its updated product snapshot.
     *
     * @param request release command
     * @param responseObserver unary response observer
     */
    @Override
    public void release(final ReleaseRequest request, final StreamObserver<ReleaseResponse> responseObserver) {
        dispatcher.respondUnary(
                "Release",
                () -> dispatcher.release(
                        request.getSku(), request.getQuantity(), request.getIdempotencyKey(), request.getExpectedVersion()),
                result -> ReleaseResponse.newBuilder()
                        .setProduct(result.product())
                        .setDeduplicated(result.deduplicated())
                        .build(),
                responseObserver);
    }

    /**
     * Streams local catalog records and honors transport readiness when a server call supports backpressure.
     *
     * @param request optional SKU prefix filter
     * @param responseObserver server-streaming response observer
     */
    @Override
    @SuppressWarnings("unchecked")
    public void listProducts(
            final ListProductsRequest request,
            final StreamObserver<ProductRecord> responseObserver) {
        final List<ProductRecord> records = dispatcher.listProducts(request.getSkuPrefix());
        if (responseObserver instanceof ServerCallStreamObserver<?> serverObserver) {
            new ProductListStream((ServerCallStreamObserver<ProductRecord>) serverObserver, records, metrics).start();
        } else {
            final InventoryRpcMetrics.Measurement measurement = metrics.begin("ListProducts", true);
            records.forEach(responseObserver::onNext);
            metrics.finish(measurement, Status.Code.OK);
            responseObserver.onCompleted();
        }
    }

    /**
     * Receives replenish events and returns a summary after the client half-closes its stream.
     *
     * @param responseObserver client-streaming response observer
     * @return request stream observer
     */
    @Override
    public StreamObserver<ReplenishItem> replenish(final StreamObserver<ReplenishSummary> responseObserver) {
        return replenisher.open(responseObserver);
    }

    /**
     * Processes order commands independently while preserving the bidirectional stream until client completion.
     *
     * @param responseObserver order event stream
     * @return command stream observer
     */
    @Override
    public StreamObserver<OrderCommand> streamOrders(final StreamObserver<OrderEvent> responseObserver) {
        return orderStream.open(responseObserver);
    }

    /**
     * Processes correlated unary commands over a persistent bidirectional stream.
     *
     * @param responseObserver correlated response stream
     * @return frame request observer
     */
    @Override
    public StreamObserver<StreamFrame> multiplexedSession(final StreamObserver<StreamFrame> responseObserver) {
        return multiplexedStream.open(responseObserver);
    }

}