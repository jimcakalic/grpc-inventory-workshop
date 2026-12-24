package com.workshop.grpc.common.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;

import com.workshop.grpc.common.retry.JitteredExponentialBackoff;

import com.workshop.grpc.registry.proto.EndpointSnapshot;
import com.workshop.grpc.registry.proto.RegistryServiceGrpc;
import com.workshop.grpc.registry.proto.ServiceEndpoint;
import com.workshop.grpc.registry.proto.WatchRequest;
import io.grpc.ManagedChannel;
import io.grpc.NameResolver;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.CallOptions;
import io.grpc.ClientCall;
import io.grpc.MethodDescriptor;
import io.grpc.Metadata;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class RegistryNameResolverTest {

    private Server inProcessServer;
    private ManagedChannel inProcessChannel;

    @AfterEach
    void tearDown() {
        if (inProcessChannel != null) {
            inProcessChannel.shutdownNow();
        }
        if (inProcessServer != null) {
            inProcessServer.shutdownNow();
        }
    }

    @Test
    void providerResolvesInventoryUriAndIgnoresOtherSchemes() {
        final ManagedChannel channel = mock(ManagedChannel.class);
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final RegistryNameResolverProvider provider =
                new RegistryNameResolverProvider(channel, scheduler);

        assertTrue(provider.isAvailable());
        assertEquals(5, provider.priority());
        assertEquals("inventory", provider.getDefaultScheme());
        assertNull(provider.newNameResolver(URI.create("dns:///example.com"), mock(NameResolver.Args.class)));

        final NameResolver resolver = provider.newNameResolver(
                URI.create("inventory:///warehouse-cluster"),
                mock(NameResolver.Args.class));
        assertNotNull(resolver);
        assertEquals("warehouse-cluster", resolver.getServiceAuthority());

        final NameResolver authorityResolver = provider.newNameResolver(
                URI.create("inventory://warehouse-cluster"),
                mock(NameResolver.Args.class));
        assertNotNull(authorityResolver);
        assertEquals("warehouse-cluster", authorityResolver.getServiceAuthority());
    }

    @Test
    void rejectsBlankAuthority() {
        final ManagedChannel channel = mock(ManagedChannel.class);
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        assertThrows(
                IllegalArgumentException.class,
                () -> new RegistryNameResolver(" ", channel, scheduler));
        assertThrows(
                IllegalArgumentException.class,
                () -> new RegistryNameResolver(null, channel, scheduler));
        assertThrows(NullPointerException.class, () -> new RegistryNameResolver("inventory", null, scheduler));
        assertThrows(NullPointerException.class, () -> new RegistryNameResolver("inventory", channel, null));
        assertThrows(NullPointerException.class, () -> new RegistryNameResolver("inventory", channel, scheduler, null));
        assertThrows(NullPointerException.class, () -> RegistryNameResolver.serviceName(null));
        assertThrows(
                IllegalArgumentException.class,
                () -> RegistryNameResolver.serviceName(URI.create("inventory:///")));
        assertThrows(
                IllegalArgumentException.class,
                () -> RegistryNameResolver.serviceName(URI.create("inventory:///warehouse/other")));
        assertThrows(
                IllegalArgumentException.class,
                () -> RegistryNameResolver.serviceName(URI.create("inventory:opaque")));
        final RegistryNameResolver resolver = new RegistryNameResolver("inventory", channel, scheduler);
        assertThrows(NullPointerException.class, () -> resolver.start(null));
        assertThrows(NullPointerException.class, () -> new RegistryNameResolverProvider(null, scheduler));
        assertThrows(NullPointerException.class, () -> new RegistryNameResolverProvider(channel, null));
        assertThrows(NullPointerException.class,
                () -> new RegistryNameResolverProvider(channel, scheduler, null));
    }

    @Test
    void streamsSnapshotsAndHandlesRefreshAndShutdown() throws Exception {
        final String serverName = InProcessServerBuilder.generateName();
        final List<StreamObserver<EndpointSnapshot>> observers = new CopyOnWriteArrayList<>();
        final CountDownLatch subscribedLatch = new CountDownLatch(1);

        inProcessServer = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(new RegistryServiceGrpc.RegistryServiceImplBase() {
                    @Override
                    public void watchEndpoints(
                            final WatchRequest request,
                            final StreamObserver<EndpointSnapshot> responseObserver) {
                        observers.add(responseObserver);
                        subscribedLatch.countDown();
                    }
                })
                .build()
                .start();

        inProcessChannel = InProcessChannelBuilder.forName(serverName)
                .directExecutor()
                .build();

        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final RegistryNameResolver resolver =
                new RegistryNameResolver("warehouse-cluster", inProcessChannel, scheduler, deterministicBackoff());
        resolver.refresh();
        assertEquals(0, observers.size());

        final List<NameResolver.ResolutionResult> results = new ArrayList<>();
        final NameResolver.Listener2 listener = new NameResolver.Listener2() {
            @Override
            public void onResult(final NameResolver.ResolutionResult resolutionResult) {
                results.add(resolutionResult);
            }

            @Override
            public void onError(final Status error) {
                // Not invoked by Listener2
            }
        };

        resolver.start(listener);
        assertThrows(IllegalStateException.class, () -> resolver.start(listener));
        assertTrue(subscribedLatch.await(2, TimeUnit.SECONDS));

        observers.get(0).onNext(EndpointSnapshot.newBuilder()
                .setServiceName("warehouse-cluster")
                .setRevision(1L)
                .addEndpoints(ServiceEndpoint.newBuilder()
                        .setInstanceId("pod-0")
                        .setHost("127.0.0.1")
                        .setPort(9091)
                        .setShardId(0)
                        .setTotalShards(1)
                        .build())
                .build());

        assertEquals(1, results.size());
        assertEquals(1, results.get(0).getAddressesOrError().getValue().size());

        resolver.refresh();
        assertEquals(2, observers.size());

        observers.get(1).onError(Status.UNAVAILABLE.withDescription("Registry restarted").asRuntimeException());
        assertEquals(2, results.size());
        assertEquals(Status.Code.UNAVAILABLE, results.get(1).getAddressesOrError().getStatus().getCode());
        final ArgumentCaptor<Runnable> reconnectCaptor = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(reconnectCaptor.capture(), eq(Duration.ofSeconds(1).toNanos()), eq(TimeUnit.NANOSECONDS));
        reconnectCaptor.getValue().run();
        assertEquals(3, observers.size());

        resolver.shutdown();
        resolver.refresh();
        resolver.shutdown();
        reconnectCaptor.getValue().run();
        assertEquals(3, observers.size());
    }

    @Test
    void schedulesReconnectWhenStreamCompletesNormally() throws Exception {
        final String serverName = InProcessServerBuilder.generateName();
        final List<StreamObserver<EndpointSnapshot>> observers = new CopyOnWriteArrayList<>();
        final CountDownLatch subscribedLatch = new CountDownLatch(1);

        inProcessServer = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(new RegistryServiceGrpc.RegistryServiceImplBase() {
                    @Override
                    public void watchEndpoints(
                            final WatchRequest request,
                            final StreamObserver<EndpointSnapshot> responseObserver) {
                        observers.add(responseObserver);
                        subscribedLatch.countDown();
                    }
                })
                .build()
                .start();

        inProcessChannel = InProcessChannelBuilder.forName(serverName)
                .directExecutor()
                .build();

        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final RegistryNameResolver resolver =
                new RegistryNameResolver("warehouse-cluster", inProcessChannel, scheduler, deterministicBackoff());

        resolver.start(new NameResolver.Listener2() {
            @Override
            public void onResult(final NameResolver.ResolutionResult resolutionResult) {
                // No-op
            }

            @Override
            public void onError(final Status error) {
                // No-op
            }
        });

        assertTrue(subscribedLatch.await(2, TimeUnit.SECONDS));
        observers.get(0).onCompleted();
        verify(scheduler).schedule(any(Runnable.class), eq(Duration.ofSeconds(1).toNanos()), eq(TimeUnit.NANOSECONDS));
        resolver.shutdown();
    }

    @Test
    void cancelsAWatchThatBecomesStaleBeforeItStarts() {
        final ManagedChannel channel = mock(ManagedChannel.class);
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        @SuppressWarnings("unchecked")
        final ClientCall<WatchRequest, EndpointSnapshot> call = mock(ClientCall.class);
        final RegistryNameResolver resolver = new RegistryNameResolver("inventory", channel, scheduler);
        when(channel.newCall(any(MethodDescriptor.class), any(CallOptions.class))).thenAnswer(invocation -> {
            resolver.shutdown();
            return call;
        });

        resolver.start(new NameResolver.Listener2() {
            @Override
            public void onResult(final NameResolver.ResolutionResult resolutionResult) {
            }

            @Override
            public void onError(final Status error) {
            }
        });

        verify(call).cancel("Registry watch superseded", null);
    }

    @Test
    void ignoresEventsFromSupersededAndShutdownWatches() {
        final ManagedChannel channel = mock(ManagedChannel.class);
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        @SuppressWarnings("unchecked")
        final ClientCall<WatchRequest, EndpointSnapshot> firstCall = mock(ClientCall.class);
        @SuppressWarnings("unchecked")
        final ClientCall<WatchRequest, EndpointSnapshot> secondCall = mock(ClientCall.class);
        final AtomicReference<ClientCall.Listener<EndpointSnapshot>> firstListener = new AtomicReference<>();
        final AtomicReference<ClientCall.Listener<EndpointSnapshot>> secondListener = new AtomicReference<>();
        doAnswer(invocation -> {
            firstListener.set(invocation.getArgument(0));
            return null;
        }).when(firstCall).start(any(), any());
        doAnswer(invocation -> {
            secondListener.set(invocation.getArgument(0));
            return null;
        }).when(secondCall).start(any(), any());
        when(channel.<WatchRequest, EndpointSnapshot>newCall(any(MethodDescriptor.class), any(CallOptions.class)))
                .thenReturn(firstCall)
                .thenReturn(secondCall);
        final RegistryNameResolver resolver = new RegistryNameResolver("inventory", channel, scheduler);
        final List<NameResolver.ResolutionResult> results = new ArrayList<>();

        resolver.start(new NameResolver.Listener2() {
            @Override
            public void onResult(final NameResolver.ResolutionResult resolutionResult) {
                results.add(resolutionResult);
            }

            @Override
            public void onError(final Status error) {
            }
        });
        resolver.refresh();

        firstListener.get().onMessage(EndpointSnapshot.getDefaultInstance());
        firstListener.get().onClose(Status.UNAVAILABLE, new Metadata());
        assertTrue(results.isEmpty());

        resolver.shutdown();
        secondListener.get().onMessage(EndpointSnapshot.getDefaultInstance());
        secondListener.get().onClose(Status.OK, new Metadata());
        resolver.shutdown();

        assertTrue(results.isEmpty());
        verify(scheduler, never()).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));
    }

    private JitteredExponentialBackoff deterministicBackoff() {
        return new JitteredExponentialBackoff(
                Duration.ofSeconds(1), Duration.ofSeconds(30), 0.0, 8, () -> 0.5);
    }
}
