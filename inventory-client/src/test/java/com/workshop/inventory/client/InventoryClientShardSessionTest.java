package com.workshop.inventory.client;

import com.workshop.grpc.common.retry.JitteredExponentialBackoff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.workshop.grpc.inventory.proto.ErrorDetail;
import com.workshop.grpc.inventory.proto.InventoryServiceGrpc;
import com.workshop.grpc.inventory.proto.ReserveRequest;
import com.workshop.grpc.inventory.proto.StreamFrame;
import com.workshop.grpc.common.routing.RoutingHeaders;
import com.workshop.inventory.client.multiplex.CorrelatedFrame;
import io.grpc.ManagedChannel;
import io.grpc.CallOptions;
import io.grpc.ClientCall;
import io.grpc.ClientCall.Listener;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class InventoryClientShardSessionTest {

    private Server server;
    private ManagedChannel channel;
    private ScheduledExecutorService scheduler;
    private InventoryClientShardSession session;

    @AfterEach
    void stopResources() {
        if (session != null) {
            session.stop();
        }
        if (channel != null) {
            channel.shutdownNow();
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        if (server != null) {
            server.shutdownNow();
        }
    }

    @Test
    void reconnectsOneShardSessionAndRoutesResponses() throws Exception {
        final AtomicInteger openedStreams = new AtomicInteger();
        final AtomicReference<String> routedInstance = new AtomicReference<>();
        final CountDownLatch interrupted = new CountDownLatch(1);
        final CountDownLatch reconnected = new CountDownLatch(1);
        final CountDownLatch responseReceived = new CountDownLatch(1);
        final CountDownLatch blankResponseReceived = new CountDownLatch(1);
        final AtomicReference<CorrelatedFrame> received = new AtomicReference<>();
        final String serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .intercept(new ServerInterceptor() {
                    @Override
                    public <RequestT, ResponseT> ServerCall.Listener<RequestT> interceptCall(
                            final ServerCall<RequestT, ResponseT> call,
                            final Metadata headers,
                            final ServerCallHandler<RequestT, ResponseT> next) {
                        routedInstance.set(headers.get(RoutingHeaders.TARGET_INSTANCE));
                        return next.startCall(call, headers);
                    }
                })
                .addService(new InventoryServiceGrpc.InventoryServiceImplBase() {
                    @Override
                    public StreamObserver<StreamFrame> multiplexedSession(
                            final StreamObserver<StreamFrame> responseObserver) {
                        final int streamNumber = openedStreams.incrementAndGet();
                        if (streamNumber == 1) {
                            responseObserver.onError(Status.UNAVAILABLE.asRuntimeException());
                            interrupted.countDown();
                        } else {
                            reconnected.countDown();
                        }
                        return new StreamObserver<>() {
                            @Override
                            public void onNext(final StreamFrame request) {
                                if ("blank-response".equals(request.getCorrelationId())) {
                                    responseObserver.onNext(StreamFrame.getDefaultInstance());
                                } else {
                                    responseObserver.onNext(StreamFrame.newBuilder()
                                            .setCorrelationId(request.getCorrelationId())
                                            .setErrorDetail(ErrorDetail.newBuilder().setMessage("routed"))
                                            .build());
                                }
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
                })
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(serverName).directExecutor().build();
        scheduler = Executors.newSingleThreadScheduledExecutor(
                Thread.ofVirtual().name("inventory-shard-session-test-", 0).factory());
        session = new InventoryClientShardSession(
                channel,
                scheduler,
                "inventory-1",
                backoff(10),
                frame -> {
                    received.set(frame);
                    responseReceived.countDown();
                },
                failure -> {
                    if (failure instanceof IllegalArgumentException) {
                        blankResponseReceived.countDown();
                    } else {
                        interrupted.countDown();
                    }
                });

        session.start();
        assertTrue(interrupted.await(2, TimeUnit.SECONDS));
        assertTrue(reconnected.await(2, TimeUnit.SECONDS));
        session.start();
        session.send(new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("shard-one")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-ONE")
                        .setQuantity(1)
                        .setIdempotencyKey("retry-one"))
                .build()));
        assertTrue(responseReceived.await(2, TimeUnit.SECONDS));
        assertEquals("routed", received.get().frame().getErrorDetail().getMessage());
        session.send(new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("blank-response")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-ONE")
                        .setQuantity(1)
                        .setIdempotencyKey("retry-blank-response"))
                .build()));
        assertTrue(blankResponseReceived.await(2, TimeUnit.SECONDS));
        assertEquals(2, openedStreams.get());
        assertEquals("inventory-1", routedInstance.get());
        session.stop();
        assertThrows(IllegalStateException.class, () -> session.send(new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("after-stop")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-ONE")
                        .setQuantity(1)
                        .setIdempotencyKey("after-stop"))
                .build())));
    }

    @Test
    void validatesConstructionAndRejectsSendingBeforeStreamStart() {
        final ScheduledExecutorService mockScheduler = mock(ScheduledExecutorService.class);
        final ManagedChannel mockChannel = mock(ManagedChannel.class);
        final JitteredExponentialBackoff policy = backoff(10);
        assertThrows(NullPointerException.class,
                () -> new InventoryClientShardSession(null, mockScheduler, "inventory-0", policy, frame -> {}, error -> {}));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientShardSession(mockChannel, null, "inventory-0", policy, frame -> {}, error -> {}));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientShardSession(mockChannel, mockScheduler, " ", policy, frame -> {}, error -> {}));
        assertThrows(IllegalArgumentException.class,
                () -> new InventoryClientShardSession(mockChannel, mockScheduler, null, policy, frame -> {}, error -> {}));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientShardSession(mockChannel, mockScheduler, "inventory-0", null, frame -> {}, error -> {}));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientShardSession(mockChannel, mockScheduler, "inventory-0", policy, null, error -> {}));
        assertThrows(NullPointerException.class,
                () -> new InventoryClientShardSession(mockChannel, mockScheduler, "inventory-0", policy, frame -> {}, null));

        final InventoryClientShardSession inactive = new InventoryClientShardSession(
                mockChannel, mockScheduler, "inventory-0", policy, frame -> {}, error -> {});
        assertThrows(IllegalStateException.class, () -> inactive.send(new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("before-start")
                .setReserveRequest(ReserveRequest.newBuilder().setSku("SKU").setQuantity(1).setIdempotencyKey("key"))
                .build())));
        inactive.stop();
    }

    @Test
    void ignoresCallbacksFromAStreamSupersededBeforeItStarts() {
        final ManagedChannel channel = mock(ManagedChannel.class);
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        @SuppressWarnings("unchecked")
        final ClientCall<StreamFrame, StreamFrame> call = mock(ClientCall.class);
        final AtomicReference<InventoryClientShardSession> sessionReference = new AtomicReference<>();
        final AtomicReference<Listener<StreamFrame>> responseListener = new AtomicReference<>();
        final AtomicInteger inboundResponses = new AtomicInteger();
        final AtomicInteger streamFailures = new AtomicInteger();
        doAnswer(invocation -> {
            responseListener.set(invocation.getArgument(0));
            return null;
        }).when(call).start(any(), any());
        when(channel.<StreamFrame, StreamFrame>newCall(any(MethodDescriptor.class), any(CallOptions.class)))
                .thenAnswer(invocation -> {
                    sessionReference.get().stop();
                    return call;
                });
        final InventoryClientShardSession session = new InventoryClientShardSession(
                channel,
                scheduler,
                "inventory-0",
                backoff(10),
                frame -> inboundResponses.incrementAndGet(),
                failure -> streamFailures.incrementAndGet());
        sessionReference.set(session);

        session.start();
        verify(call).cancel("Shard stream superseded", null);
        responseListener.get().onMessage(StreamFrame.newBuilder()
                .setCorrelationId("stale")
                .setErrorDetail(ErrorDetail.newBuilder().setMessage("late"))
                .build());
        responseListener.get().onClose(Status.UNAVAILABLE, new Metadata());

        assertEquals(0, inboundResponses.get());
        assertEquals(0, streamFailures.get());
    }

    @Test
    void cancelsACallThatBecomesStaleBeforeTheGrpcObserverStarts() {
        final ManagedChannel channel = mock(ManagedChannel.class);
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        @SuppressWarnings("unchecked")
        final ClientCall<StreamFrame, StreamFrame> call = mock(ClientCall.class);
        final AtomicReference<InventoryClientShardSession> sessionReference = new AtomicReference<>();
        when(channel.<StreamFrame, StreamFrame>newCall(any(MethodDescriptor.class), any(CallOptions.class)))
                .thenAnswer(invocation -> {
                    sessionReference.get().stop();
                    return call;
                });
        final InventoryClientShardSession session = new InventoryClientShardSession(
                channel, scheduler, "inventory-0", backoff(10), frame -> {}, error -> {});
        sessionReference.set(session);

        session.start();

        verify(call).cancel("Shard stream superseded", null);
        assertThrows(IllegalStateException.class, () -> session.send(new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("stale-stream")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU")
                        .setQuantity(1)
                        .setIdempotencyKey("stale-stream"))
                .build())));
    }

    @Test
    void ignoresAQueuedReconnectAfterTheShardSessionStops() throws Exception {
        final AtomicInteger openedStreams = new AtomicInteger();
        final AtomicReference<Runnable> reconnect = new AtomicReference<>();
        final CountDownLatch interrupted = new CountDownLatch(1);
        final String serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(new InventoryServiceGrpc.InventoryServiceImplBase() {
                    @Override
                    public StreamObserver<StreamFrame> multiplexedSession(
                            final StreamObserver<StreamFrame> responseObserver) {
                        openedStreams.incrementAndGet();
                        responseObserver.onError(Status.UNAVAILABLE.asRuntimeException());
                        return new StreamObserver<>() {
                            @Override
                            public void onNext(final StreamFrame frame) {
                            }

                            @Override
                            public void onError(final Throwable throwable) {
                            }

                            @Override
                            public void onCompleted() {
                            }
                        };
                    }
                })
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(serverName).directExecutor().build();
        final ScheduledExecutorService recordingScheduler = mock(ScheduledExecutorService.class);
        final ScheduledFuture<?> reconnectTask = mock(ScheduledFuture.class);
        doAnswer(invocation -> {
            reconnect.set(invocation.getArgument(0));
            return reconnectTask;
        }).when(recordingScheduler).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));
        session = new InventoryClientShardSession(
                channel,
                recordingScheduler,
                "inventory-0",
                backoff(10),
                frame -> {},
                failure -> interrupted.countDown());

        session.start();
        assertTrue(interrupted.await(2, TimeUnit.SECONDS));
        assertTrue(reconnect.get() != null);
        assertThrows(IllegalStateException.class, () -> session.send(new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("while-reconnecting")
                .setReserveRequest(ReserveRequest.newBuilder().setSku("SKU").setQuantity(1).setIdempotencyKey("retry"))
                .build())));
        session.stop();
        verify(reconnectTask).cancel(false);
        reconnect.get().run();

        assertEquals(1, openedStreams.get());
    }

    @Test
    void suppressesDuplicateAndSupersededReconnectCallbacks() {
        final ManagedChannel channel = mock(ManagedChannel.class);
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        @SuppressWarnings("unchecked")
        final ClientCall<StreamFrame, StreamFrame> firstCall = mock(ClientCall.class);
        @SuppressWarnings("unchecked")
        final ClientCall<StreamFrame, StreamFrame> secondCall = mock(ClientCall.class);
        final AtomicInteger callCount = new AtomicInteger();
        final AtomicReference<Listener<StreamFrame>> firstListener = new AtomicReference<>();
        final AtomicReference<Listener<StreamFrame>> secondListener = new AtomicReference<>();
        final AtomicReference<Runnable> reconnect = new AtomicReference<>();
        final ScheduledFuture<?> reconnectTask = mock(ScheduledFuture.class);
        doAnswer(invocation -> {
            firstListener.set(invocation.getArgument(0));
            return null;
        }).when(firstCall).start(any(), any());
        doAnswer(invocation -> {
            secondListener.set(invocation.getArgument(0));
            return null;
        }).when(secondCall).start(any(), any());
        when(channel.<StreamFrame, StreamFrame>newCall(any(MethodDescriptor.class), any(CallOptions.class)))
                .thenAnswer(invocation -> callCount.getAndIncrement() == 0 ? firstCall : secondCall);
        doAnswer(invocation -> {
            reconnect.set(invocation.getArgument(0));
            return reconnectTask;
        }).when(scheduler).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));
        session = new InventoryClientShardSession(channel, scheduler, "inventory-0", backoff(10), frame -> {}, error -> {});

        session.start();
        firstListener.get().onClose(Status.OK, new Metadata());
        firstListener.get().onClose(Status.UNAVAILABLE, new Metadata());
        reconnect.get().run();
        firstListener.get().onClose(Status.UNAVAILABLE, new Metadata());

        assertTrue(secondListener.get() != null);
        verify(scheduler).schedule(any(Runnable.class), anyLong(), eq(TimeUnit.NANOSECONDS));
        session.stop();
    }

    private JitteredExponentialBackoff backoff(final long initialDelayMillis) {
        return new JitteredExponentialBackoff(
                Duration.ofMillis(initialDelayMillis), Duration.ofSeconds(30), 0.0, 8, () -> 0.5);
    }
}