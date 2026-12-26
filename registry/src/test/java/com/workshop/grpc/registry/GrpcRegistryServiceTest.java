package com.workshop.grpc.registry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.workshop.grpc.registry.proto.EndpointSnapshot;
import com.workshop.grpc.registry.proto.RegistrationAck;
import com.workshop.grpc.registry.proto.RegistrationRequest;
import com.workshop.grpc.registry.proto.RegistryServiceGrpc;
import com.workshop.grpc.registry.proto.WatchRequest;
import com.workshop.transport.telemetry.GrpcTransportMetrics;
import com.workshop.transport.telemetry.GrpcTransportTelemetryConfiguration;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class GrpcRegistryServiceTest {

    private Server server;
    private ManagedChannel channel;

    @AfterEach
    void tearDown() {
        if (channel != null) {
            channel.shutdownNow();
        }
        if (server != null) {
            server.shutdownNow();
        }
    }

    @Test
    void validatesRegisteredEndpointInvariants() {
        final Instant now = Instant.now();
        assertThrows(IllegalArgumentException.class,
                () -> new RegisteredEndpoint(null, "svc", "127.0.0.1", 9091, 0, 1, now));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisteredEndpoint("", "svc", "127.0.0.1", 9091, 0, 1, now));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisteredEndpoint("id", null, "127.0.0.1", 9091, 0, 1, now));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisteredEndpoint("id", " ", "127.0.0.1", 9091, 0, 1, now));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisteredEndpoint("id", "svc", "", 9091, 0, 1, now));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisteredEndpoint("id", "svc", null, 9091, 0, 1, now));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisteredEndpoint("id", "svc", "127.0.0.1", 0, 0, 1, now));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisteredEndpoint("id", "svc", "127.0.0.1", 9091, 2, 2, now));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisteredEndpoint("id", "svc", "127.0.0.1", 9091, -1, 2, now));
        assertThrows(IllegalArgumentException.class,
                () -> new RegisteredEndpoint("id", "svc", "127.0.0.1", 9091, 0, 0, now));
        assertThrows(NullPointerException.class,
                () -> new RegisteredEndpoint("id", "svc", "127.0.0.1", 9091, 0, 1, null));
        assertThrows(NullPointerException.class, () -> RegisteredEndpoint.fromRegistration(null, now));
    }

    @Test
    void registersHeartbeatsPushesSnapshotsAndEvictsOnStreamClosure() throws Exception {
        final EndpointCatalog catalog = new EndpointCatalog(new SimpleMeterRegistry());
        final GrpcRegistryService service = new GrpcRegistryService(catalog);
        final SimpleMeterRegistry telemetryRegistry = new SimpleMeterRegistry();
        final GrpcTransportTelemetryConfiguration telemetryConfiguration = new GrpcTransportTelemetryConfiguration();
        final GrpcTransportMetrics transportMetrics =
                telemetryConfiguration.grpcTransportMetrics(telemetryRegistry);

        final String serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(service)
                .intercept(telemetryConfiguration.grpcServerTelemetryInterceptor(
                        telemetryConfiguration.telemetryContextFactory(), transportMetrics))
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(serverName)
                .directExecutor()
                .intercept(telemetryConfiguration.grpcClientTelemetryInterceptor(
                        telemetryConfiguration.telemetryContextFactory(), transportMetrics))
                .build();

        final RegistryServiceGrpc.RegistryServiceStub asyncStub = RegistryServiceGrpc.newStub(channel);
        final List<EndpointSnapshot> snapshots = new CopyOnWriteArrayList<>();
        final CountDownLatch initialLatch = new CountDownLatch(1);
        final CountDownLatch registeredLatch = new CountDownLatch(2);
        final CountDownLatch evictedLatch = new CountDownLatch(3);

        asyncStub.watchEndpoints(
                WatchRequest.newBuilder().setServiceName("warehouse-cluster").build(),
                new StreamObserver<>() {
                    @Override
                    public void onNext(final EndpointSnapshot value) {
                        snapshots.add(value);
                        initialLatch.countDown();
                        registeredLatch.countDown();
                        evictedLatch.countDown();
                    }

                    @Override
                    public void onError(final Throwable t) {
                        // Stream closed on channel shutdown
                    }

                    @Override
                    public void onCompleted() {
                        // No-op
                    }
                });

        assertTrue(initialLatch.await(2, TimeUnit.SECONDS));
        assertEquals(0, snapshots.get(0).getEndpointsCount());

        final CountDownLatch ackLatch = new CountDownLatch(1);
        final StreamObserver<RegistrationRequest> heartbeatStream =
                asyncStub.registerAndHeartbeat(new StreamObserver<>() {
                    @Override
                    public void onNext(final RegistrationAck value) {
                        assertTrue(value.getAccepted());
                        ackLatch.countDown();
                    }

                    @Override
                    public void onError(final Throwable t) {
                        // Not expected
                    }

                    @Override
                    public void onCompleted() {
                        // Expected
                    }
                });

        heartbeatStream.onNext(RegistrationRequest.newBuilder()
                .setInstanceId("pod-0")
                .setServiceName("warehouse-cluster")
                .setHost("10.0.0.1")
                .setPort(9091)
                .setShardId(0)
                .setTotalShards(3)
                .build());

        assertTrue(registeredLatch.await(2, TimeUnit.SECONDS));
        assertEquals(1, snapshots.get(1).getEndpointsCount());
        assertEquals("pod-0", snapshots.get(1).getEndpoints(0).getInstanceId());

        // Sending identical heartbeat does not increment revision
        heartbeatStream.onNext(RegistrationRequest.newBuilder()
                .setInstanceId("pod-0")
                .setServiceName("warehouse-cluster")
                .setHost("10.0.0.1")
                .setPort(9091)
                .setShardId(0)
                .setTotalShards(3)
                .build());
        assertEquals(2, snapshots.size());

        // Completing stream evicts endpoint immediately
        heartbeatStream.onCompleted();
        assertTrue(ackLatch.await(2, TimeUnit.SECONDS));
        assertTrue(evictedLatch.await(2, TimeUnit.SECONDS));
        assertEquals(0, snapshots.get(2).getEndpointsCount());

        final String registerMethod = RegistryServiceGrpc.getRegisterAndHeartbeatMethod().getFullMethodName();
        assertEquals(1.0, telemetryRegistry.get("grpc.transport.rpc.calls")
                .tags("side", "client", "method", registerMethod)
                .counter()
                .count());
        assertEquals(1.0, telemetryRegistry.get("grpc.transport.rpc.calls")
                .tags("side", "server", "method", registerMethod)
                .counter()
                .count());
        assertEquals(0.0, telemetryRegistry.get("grpc.transport.streams.active")
                .tags("side", "server", "method", registerMethod)
                .gauge()
                .value());
        telemetryRegistry.close();
    }

    @Test
    void rejectsBlankWatchServiceNameAndExpiresStaleEntries() {
        final Instant baseTime = Instant.parse("2026-12-21T15:00:00Z");
        final Clock fixedClock = Clock.fixed(baseTime.plusSeconds(10), ZoneOffset.UTC);
        final EndpointCatalog catalog = new EndpointCatalog(new SimpleMeterRegistry(), fixedClock);

        catalog.recordHeartbeat(new RegisteredEndpoint(
                "stale-pod", "warehouse-cluster", "10.0.0.5", 9091, 0, 1, baseTime));
        catalog.evictExpiredEndpoints(Duration.ofSeconds(5));
        catalog.evictInstance("");
        catalog.evictInstance(null);

        final RegistryGrpcServerLifecycle lifecycle = new RegistryGrpcServerLifecycle(
                new GrpcRegistryService(catalog),
                catalog,
                0,
                true,
                6000L,
                1000L);
        assertFalse(lifecycle.isRunning());
        lifecycle.start();
        assertTrue(lifecycle.isRunning());
        lifecycle.start();
        lifecycle.stop();
        assertFalse(lifecycle.isRunning());
        lifecycle.stop();

        final GrpcRegistryService service = new GrpcRegistryService(catalog);
        assertThrows(StatusRuntimeException.class, () ->
                service.watchEndpoints(
                        WatchRequest.newBuilder().setServiceName("").build(),
                        new ThrowingObserver()));
    }

    @Test
    void broadcastsEveryTopologyFieldAndHandlesEmptyOrFailedWatchers() {
        final Instant baseTime = Instant.parse("2026-12-21T15:00:00Z");
        final Clock fixedClock = Clock.fixed(baseTime.plusSeconds(5), ZoneOffset.UTC);
        final EndpointCatalog catalog = new EndpointCatalog(new SimpleMeterRegistry(), fixedClock);
        final RegisteredEndpoint baseline = endpoint("10.0.0.1", 9091, 0, 3, baseTime);
        catalog.recordHeartbeat(baseline);
        catalog.evictInstance("absent");
        catalog.evictExpiredEndpoints(Duration.ofSeconds(10));

        final List<EndpointSnapshot> snapshots = new CopyOnWriteArrayList<>();
        final StreamObserver<EndpointSnapshot> watcher = new StreamObserver<>() {
            @Override
            public void onNext(final EndpointSnapshot snapshot) {
                snapshots.add(snapshot);
            }

            @Override
            public void onError(final Throwable throwable) {
            }

            @Override
            public void onCompleted() {
            }
        };
        catalog.unsubscribeWatcher("unknown", watcher);
        catalog.subscribeWatcher("inventory", watcher);
        catalog.unsubscribeWatcher("inventory", watcher);
        catalog.recordHeartbeat(endpoint("10.0.0.2", 9091, 0, 3, baseTime));
        assertEquals(1, snapshots.size());

        catalog.subscribeWatcher("inventory", watcher);
        catalog.recordHeartbeat(endpoint("10.0.0.2", 9092, 0, 3, baseTime));
        catalog.recordHeartbeat(endpoint("10.0.0.2", 9092, 1, 3, baseTime));
        catalog.recordHeartbeat(endpoint("10.0.0.2", 9092, 1, 4, baseTime));
        assertEquals(5, snapshots.size());

        final AtomicBoolean firstNotification = new AtomicBoolean(true);
        final StreamObserver<EndpointSnapshot> failedWatcher = new StreamObserver<>() {
            @Override
            public void onNext(final EndpointSnapshot snapshot) {
                if (!firstNotification.getAndSet(false)) {
                    throw new IllegalStateException("watch subscriber ended");
                }
            }

            @Override
            public void onError(final Throwable throwable) {
            }

            @Override
            public void onCompleted() {
            }
        };
        catalog.subscribeWatcher("inventory", failedWatcher);
        catalog.recordHeartbeat(endpoint("10.0.0.2", 9092, 1, 4, baseTime.plusSeconds(1)));
        catalog.unsubscribeWatcher("inventory", failedWatcher);
        catalog.evictExpiredEndpoints(Duration.ofSeconds(2));
        assertEquals(0, snapshots.getLast().getEndpointsCount());
    }

    @Test
    void rejectsMalformedHeartbeatAndSupportsOrdinaryWatchObservers() {
        final EndpointCatalog catalog = new EndpointCatalog(new SimpleMeterRegistry());
        final GrpcRegistryService service = new GrpcRegistryService(catalog);
        final AtomicReference<Throwable> registrationFailure = new AtomicReference<>();
        final StreamObserver<RegistrationAck> acknowledgements = new StreamObserver<>() {
            @Override
            public void onNext(final RegistrationAck acknowledgement) {
            }

            @Override
            public void onError(final Throwable throwable) {
                registrationFailure.set(throwable);
            }

            @Override
            public void onCompleted() {
            }
        };
        final StreamObserver<RegistrationRequest> invalidRegistration = service.registerAndHeartbeat(acknowledgements);
        invalidRegistration.onNext(RegistrationRequest.getDefaultInstance());
        assertEquals(Status.Code.INVALID_ARGUMENT, Status.fromThrowable(registrationFailure.get()).getCode());
        invalidRegistration.onError(Status.UNAVAILABLE.asRuntimeException());

        final List<EndpointSnapshot> ordinarySnapshots = new CopyOnWriteArrayList<>();
        service.watchEndpoints(
                WatchRequest.newBuilder().setServiceName("ordinary-observer").build(),
                new StreamObserver<>() {
                    @Override
                    public void onNext(final EndpointSnapshot snapshot) {
                        ordinarySnapshots.add(snapshot);
                    }

                    @Override
                    public void onError(final Throwable throwable) {
                    }

                    @Override
                    public void onCompleted() {
                    }
                });
        assertEquals(1, ordinarySnapshots.size());
        assertEquals("ordinary-observer", ordinarySnapshots.getFirst().getServiceName());
    }

    private static RegisteredEndpoint endpoint(
            final String host,
            final int port,
            final int shardId,
            final int totalShards,
            final Instant heartbeat) {
        return new RegisteredEndpoint("inventory-0", "inventory", host, port, shardId, totalShards, heartbeat);
    }

    private static final class ThrowingObserver implements StreamObserver<EndpointSnapshot> {
        @Override
        public void onNext(final EndpointSnapshot value) {
            // No-op
        }

        @Override
        public void onError(final Throwable throwable) {
            throw (StatusRuntimeException) throwable;
        }

        @Override
        public void onCompleted() {
            // No-op
        }
    }
}
