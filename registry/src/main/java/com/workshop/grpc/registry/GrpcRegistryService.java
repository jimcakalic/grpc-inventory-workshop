package com.workshop.grpc.registry;

import com.workshop.grpc.registry.proto.EndpointSnapshot;
import com.workshop.grpc.registry.proto.RegistrationAck;
import com.workshop.grpc.registry.proto.RegistrationRequest;
import com.workshop.grpc.registry.proto.RegistryServiceGrpc;
import com.workshop.grpc.registry.proto.WatchRequest;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * gRPC service implementation handling server pod registration heartbeats and push-based
 * client topology watch streams.
 */
@Service
public final class GrpcRegistryService extends RegistryServiceGrpc.RegistryServiceImplBase {

    private static final Logger LOG = LoggerFactory.getLogger(GrpcRegistryService.class);

    private final EndpointCatalog catalog;

    /**
     * Creates the registry gRPC service backed by an {@link EndpointCatalog}.
     *
     * @param catalog thread-safe endpoint catalog
     */
    public GrpcRegistryService(final EndpointCatalog catalog) {
        super();
        this.catalog = Objects.requireNonNull(catalog, "catalog must not be null");
    }

    @Override
    public StreamObserver<RegistrationRequest> registerAndHeartbeat(
            final StreamObserver<RegistrationAck> responseObserver) {
        final AtomicReference<String> boundInstanceId = new AtomicReference<>();
        return new StreamObserver<>() {
            @Override
            public void onNext(final RegistrationRequest request) {
                try {
                    final RegisteredEndpoint endpoint =
                            RegisteredEndpoint.fromRegistration(request, Instant.now());
                    boundInstanceId.set(endpoint.instanceId());
                    catalog.recordHeartbeat(endpoint);
                } catch (IllegalArgumentException ex) {
                    responseObserver.onError(
                            Status.INVALID_ARGUMENT.withDescription(ex.getMessage()).asRuntimeException());
                }
            }

            @Override
            public void onError(final Throwable throwable) {
                final String instanceId = boundInstanceId.get();
                LOG.warn("Heartbeat stream interrupted for instance '{}'", instanceId);
                catalog.evictInstance(instanceId);
            }

            @Override
            public void onCompleted() {
                final String instanceId = boundInstanceId.get();
                catalog.evictInstance(instanceId);
                responseObserver.onNext(RegistrationAck.newBuilder()
                        .setAccepted(true)
                        .setMessage("Deregistered instance " + instanceId)
                        .build());
                responseObserver.onCompleted();
            }
        };
    }

    @Override
    public void watchEndpoints(
            final WatchRequest request,
            final StreamObserver<EndpointSnapshot> responseObserver) {
        final String serviceName = request.getServiceName();
        if (serviceName.isBlank()) {
            responseObserver.onError(
                    Status.INVALID_ARGUMENT
                            .withDescription("service_name must not be blank")
                            .asRuntimeException());
            return;
        }
        if (responseObserver instanceof ServerCallStreamObserver<EndpointSnapshot> serverObserver) {
            serverObserver.setOnCancelHandler(() -> catalog.unsubscribeWatcher(serviceName, responseObserver));
        }
        catalog.subscribeWatcher(serviceName, responseObserver);
    }
}
