package com.workshop.inventory.server.registration;

import com.workshop.grpc.common.retry.JitteredExponentialBackoff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.workshop.grpc.registry.proto.RegistrationAck;
import com.workshop.grpc.registry.proto.RegistrationRequest;
import com.workshop.grpc.registry.proto.RegistryServiceGrpc;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import java.util.List;
import java.time.Duration;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class RegistryRegistrationLifecycleTest {

    private Server server;
    private ManagedChannel channel;
    private RegistryRegistrationLifecycle lifecycle;

    @AfterEach
    void stopResources() {
        if (lifecycle != null) {
            lifecycle.stop();
        }
        if (channel != null) {
            channel.shutdownNow();
        }
        if (server != null) {
            server.shutdownNow();
        }
    }

    @Test
    void registersShardIdentityAndCompletesItsHeartbeatStream() throws Exception {
        final List<RegistrationRequest> requests = new CopyOnWriteArrayList<>();
        final CountDownLatch registered = new CountDownLatch(1);
        startRegistry(new RegistryServiceGrpc.RegistryServiceImplBase() {
            @Override
            public StreamObserver<RegistrationRequest> registerAndHeartbeat(
                    final StreamObserver<RegistrationAck> responseObserver) {
                return new StreamObserver<>() {
                    @Override
                    public void onNext(final RegistrationRequest request) {
                        requests.add(request);
                        registered.countDown();
                    }

                    @Override
                    public void onError(final Throwable throwable) {
                    }

                    @Override
                    public void onCompleted() {
                        responseObserver.onNext(RegistrationAck.newBuilder()
                                .setAccepted(false)
                                .setMessage("demonstration rejection")
                                .build());
                        responseObserver.onCompleted();
                    }
                };
            }
        });
        lifecycle = new RegistryRegistrationLifecycle(
                channel,
                new ShardIdentity("inventory-2", "inventory", 2, 3, "inventory-2.local", 9191),
                60_000L,
                backoff(20));

        lifecycle.start();
        assertTrue(registered.await(2, TimeUnit.SECONDS));
        assertTrue(lifecycle.isRunning());
        assertTrue(lifecycle.isAutoStartup());
        assertEquals(10, lifecycle.getPhase());
        assertEquals("inventory-2", requests.getFirst().getInstanceId());
        assertEquals(2, requests.getFirst().getShardId());
        lifecycle.sendHeartbeat();
        lifecycle.refreshRegistration();
        assertEquals(2, requests.size());
        lifecycle.start();
        assertEquals(2, requests.size());

        final AtomicBoolean stopped = new AtomicBoolean();
        lifecycle.stop(() -> stopped.set(true));
        assertTrue(stopped.get());
        assertFalse(lifecycle.isRunning());
        lifecycle.sendHeartbeat();
        lifecycle.refreshRegistration();
        assertEquals(2, requests.size());
        lifecycle.stop();
    }

    @Test
    void reconnectsAfterRegistryStreamInterruption() throws Exception {
        final List<RegistrationRequest> requests = new CopyOnWriteArrayList<>();
        final CountDownLatch reconnected = new CountDownLatch(1);
        final AtomicInteger streamNumber = new AtomicInteger();
        startRegistry(new RegistryServiceGrpc.RegistryServiceImplBase() {
            @Override
            public StreamObserver<RegistrationRequest> registerAndHeartbeat(
                    final StreamObserver<RegistrationAck> responseObserver) {
                final int currentStream = streamNumber.incrementAndGet();
                return new StreamObserver<>() {
                    @Override
                    public void onNext(final RegistrationRequest request) {
                        requests.add(request);
                        if (currentStream == 1) {
                            responseObserver.onError(Status.UNAVAILABLE.asRuntimeException());
                        } else {
                            reconnected.countDown();
                        }
                    }

                    @Override
                    public void onError(final Throwable throwable) {
                    }

                    @Override
                    public void onCompleted() {
                        if (currentStream > 1) {
                            responseObserver.onNext(RegistrationAck.newBuilder().setAccepted(true).build());
                        }
                        responseObserver.onCompleted();
                    }
                };
            }
        });
        lifecycle = new RegistryRegistrationLifecycle(
                channel,
                new ShardIdentity("inventory-0", "inventory", 0, 3, "localhost", 9091),
                20L,
                backoff(20));

        lifecycle.start();

        assertTrue(reconnected.await(2, TimeUnit.SECONDS));
        assertTrue(requests.size() >= 2);
        assertTrue(lifecycle.isRunning());
        lifecycle.stop();
    }

    @Test
    void validatesLifecycleDependenciesAndHeartbeatInterval() {
        final ShardIdentity identity = new ShardIdentity("inventory-0", "inventory", 0, 3, "localhost", 9091);
        final ManagedChannel validChannel = mock(ManagedChannel.class);
        final JitteredExponentialBackoff policy = backoff(20);
        assertThrows(NullPointerException.class, () -> new RegistryRegistrationLifecycle(null, identity, 1000, policy));
        assertThrows(NullPointerException.class,
                () -> new RegistryRegistrationLifecycle(mock(ManagedChannel.class), null, 1000, policy));
        assertThrows(IllegalArgumentException.class,
                () -> new RegistryRegistrationLifecycle(validChannel, identity, 0, policy));
        assertThrows(IllegalArgumentException.class,
                () -> new RegistryRegistrationLifecycle(validChannel, identity, -1, policy));
        assertThrows(NullPointerException.class,
                () -> new RegistryRegistrationLifecycle(validChannel, identity, 1000, null));
    }

    @Test
    void stopsWhileAReconnectIsWaitingForItsDelay() throws Exception {
        final CountDownLatch interrupted = new CountDownLatch(1);
        startRegistry(new RegistryServiceGrpc.RegistryServiceImplBase() {
            @Override
            public StreamObserver<RegistrationRequest> registerAndHeartbeat(
                    final StreamObserver<RegistrationAck> responseObserver) {
                return new StreamObserver<>() {
                    @Override
                    public void onNext(final RegistrationRequest request) {
                        responseObserver.onError(Status.UNAVAILABLE.asRuntimeException());
                        interrupted.countDown();
                    }

                    @Override
                    public void onError(final Throwable throwable) {
                    }

                    @Override
                    public void onCompleted() {
                        responseObserver.onCompleted();
                    }
                };
            }
        });
        lifecycle = new RegistryRegistrationLifecycle(
                channel,
                new ShardIdentity("inventory-0", "inventory", 0, 3, "localhost", 9091),
                60_000L,
                backoff(60_000));

        lifecycle.start();
        assertTrue(interrupted.await(2, TimeUnit.SECONDS));
        lifecycle.stop();

        assertFalse(lifecycle.isRunning());
    }

    private void startRegistry(final RegistryServiceGrpc.RegistryServiceImplBase registryService) throws Exception {
        final String serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(registryService)
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(serverName)
                .directExecutor()
                .build();
    }

    private JitteredExponentialBackoff backoff(final long delayMillis) {
        return new JitteredExponentialBackoff(
                Duration.ofMillis(delayMillis), Duration.ofMinutes(2), 0.0, 8, () -> 0.5);
    }
}