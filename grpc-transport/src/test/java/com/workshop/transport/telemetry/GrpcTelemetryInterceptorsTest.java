package com.workshop.transport.telemetry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.ServerCalls;
import io.grpc.stub.StreamObserver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class GrpcTelemetryInterceptorsTest {

    private static final String SERVICE = "demo.TelemetryService";
    private static final String VALID_TRACEPARENT =
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    private static final String OTHER_TRACEPARENT =
            "00-1234567890abcdef1234567890abcdef-1234567890abcdef-01";
    private static final MethodDescriptor.Marshaller<String> STRING_MARSHALLER = new MethodDescriptor.Marshaller<>() {
        @Override
        public InputStream stream(final String value) {
            return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public String parse(final InputStream stream) {
            try {
                return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            } catch (java.io.IOException exception) {
                throw new IllegalStateException("Unable to read test message", exception);
            }
        }
    };
    private static final MethodDescriptor<String, String> UNARY = method("Unary", MethodDescriptor.MethodType.UNARY);
    private static final MethodDescriptor<String, String> BIDI = method("Bidi", MethodDescriptor.MethodType.BIDI_STREAMING);

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final GrpcTransportMetrics metrics = new GrpcTransportMetrics(registry, 100);
    private final TelemetryContextFactory contextFactory = new TelemetryContextFactory();
    private io.grpc.Server server;
    private io.grpc.ManagedChannel channel;
    private ExecutorService rpcExecutor;

    @AfterEach
    void closeResources() {
        if (channel != null) {
            channel.shutdownNow();
        }
        if (server != null) {
            server.shutdownNow();
        }
        if (rpcExecutor != null) {
            rpcExecutor.shutdownNow();
            try {
                rpcExecutor.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        registry.close();
        MDC.clear();
    }

    @Test
    void propagatesMetadataAndMdcAcrossUnaryAndBidirectionalCallsAndRecordsBoundedSlis() throws Exception {
        final AtomicReference<String> receivedCorrelation = new AtomicReference<>();
        final AtomicReference<String> receivedTrace = new AtomicReference<>();
        final AtomicReference<String> receivedMdcCorrelation = new AtomicReference<>();
        final AtomicReference<String> callbackMdcCorrelation = new AtomicReference<>();
        final var definition = io.grpc.ServerServiceDefinition.builder(SERVICE)
                .addMethod(UNARY, ServerCalls.asyncUnaryCall((String request, StreamObserver<String> response) -> {
                    captureServerContext(receivedCorrelation, receivedTrace, receivedMdcCorrelation);
                    response.onNext("reply:" + request);
                    response.onCompleted();
                }))
                .addMethod(BIDI, ServerCalls.asyncBidiStreamingCall(response -> new StreamObserver<String>() {
                    @Override
                    public void onNext(final String request) {
                        captureServerContext(receivedCorrelation, receivedTrace, receivedMdcCorrelation);
                        response.onNext("echo:" + request);
                    }

                    @Override
                    public void onError(final Throwable failure) {
                        response.onError(failure);
                    }

                    @Override
                    public void onCompleted() {
                        response.onCompleted();
                    }
                }))
                .build();
        server = InProcessServerBuilder.forName("telemetry-test")
                .directExecutor()
                .addService(definition)
                .intercept(new GrpcServerTelemetryInterceptor(contextFactory, metrics))
                .build()
                .start();
        channel = InProcessChannelBuilder.forName("telemetry-test")
                .directExecutor()
                .intercept(new GrpcClientTelemetryInterceptor(contextFactory, metrics))
                .build();

        MDC.put(RpcTelemetryContext.MDC_CORRELATION, "workshop-42");
        MDC.put(RpcTelemetryContext.MDC_TRACEPARENT, VALID_TRACEPARENT);
        MDC.put("outer-context", "preserved");
        final CallResult unary = invoke(UNARY, "request", callbackMdcCorrelation);
        final CallResult bidi = invoke(BIDI, "stream-frame", callbackMdcCorrelation);

        assertEquals("reply:request", unary.messages().getFirst());
        assertEquals("echo:stream-frame", bidi.messages().getFirst());
        assertEquals(Status.Code.OK, unary.status().getCode());
        assertEquals(Status.Code.OK, bidi.status().getCode());
        assertEquals("workshop-42", receivedCorrelation.get());
        assertEquals(VALID_TRACEPARENT, receivedTrace.get());
        assertEquals("workshop-42", receivedMdcCorrelation.get());
        assertEquals("workshop-42", callbackMdcCorrelation.get());
        assertEquals("workshop-42", MDC.get(RpcTelemetryContext.MDC_CORRELATION));
        assertEquals("preserved", MDC.get("outer-context"));
        assertEquals("workshop-42", unary.headers().get(RpcTelemetryContext.CORRELATION_KEY));
        assertEquals(VALID_TRACEPARENT, unary.headers().get(RpcTelemetryContext.TRACE_KEY));

        assertRpcMeters("client", UNARY, 1.0);
        assertRpcMeters("server", UNARY, 1.0);
        assertRpcMeters("client", BIDI, 1.0);
        assertRpcMeters("server", BIDI, 1.0);
        assertEquals(0.0, registry.get("grpc.transport.rpc.active")
                .tags("side", "client", "method", UNARY.getFullMethodName()).gauge().value());
        assertEquals(0.0, registry.get("grpc.transport.rpc.active")
                .tags("side", "server", "method", BIDI.getFullMethodName()).gauge().value());
        assertEquals(0.0, registry.get("grpc.transport.streams.active")
                .tags("side", "client", "method", BIDI.getFullMethodName()).gauge().value());
        assertTrue(registry.getMeters().stream()
                .filter(meter -> meter.getId().getName().startsWith("grpc.transport."))
                .flatMap(meter -> meter.getId().getTags().stream())
                .noneMatch(tag -> List.of("correlationId", "traceparent", "sku", "itemId").contains(tag.getKey())));
    }

    @Test
    void restoresMdcWhenServerCallbackThrowsAndRecordsInternalOutcome() {
        final ServerCall<String, String> call = mock(ServerCall.class);
        when(call.getMethodDescriptor()).thenReturn(UNARY);
        final Metadata headers = telemetryHeaders("external-9", VALID_TRACEPARENT);
        final ServerCallHandler<String, String> handler = (serverCall, requestHeaders) -> new ServerCall.Listener<>() {
            @Override
            public void onMessage(final String message) {
                assertEquals("external-9", MDC.get(RpcTelemetryContext.MDC_CORRELATION));
                assertEquals(VALID_TRACEPARENT, MDC.get(RpcTelemetryContext.MDC_TRACEPARENT));
                throw new IllegalStateException("handler failure");
            }
        };
        final GrpcServerTelemetryInterceptor interceptor = new GrpcServerTelemetryInterceptor(contextFactory, metrics);
        MDC.put(RpcTelemetryContext.MDC_CORRELATION, "outer-id");
        MDC.put("outer-context", "retained");
        final ServerCall.Listener<String> listener = interceptor.interceptCall(call, headers, handler);

        assertThrows(IllegalStateException.class, () -> listener.onMessage("request"));

        assertEquals("outer-id", MDC.get(RpcTelemetryContext.MDC_CORRELATION));
        assertEquals("retained", MDC.get("outer-context"));
        assertEquals(1.0, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", "server", "method", UNARY.getFullMethodName(), "status", "internal")
                .counter().count());
    }

    @Test
    void enablesDebugCallbackLoggingWhileTheTelemetryMdcScopeIsActive() {
        final LoggerContext loggerContext = (LoggerContext) LogManager.getContext(false);
        final LoggerConfig loggerConfig = loggerContext.getConfiguration()
                .getLoggerConfig(GrpcServerTelemetryInterceptor.class.getName());
        final Level previousLevel = loggerConfig.getLevel();
        loggerConfig.setLevel(Level.DEBUG);
        loggerContext.updateLoggers();
        try {
            final ServerCall<String, String> call = mock(ServerCall.class);
            when(call.getMethodDescriptor()).thenReturn(UNARY);
            final ServerCallHandler<String, String> handler =
                    (serverCall, headers) -> new ServerCall.Listener<>() {
                        @Override
                        public void onMessage(final String message) {
                            assertEquals("debug-correlation", MDC.get(RpcTelemetryContext.MDC_CORRELATION));
                            assertEquals(VALID_TRACEPARENT, MDC.get(RpcTelemetryContext.MDC_TRACEPARENT));
                        }
                    };
            final GrpcServerTelemetryInterceptor interceptor =
                    new GrpcServerTelemetryInterceptor(contextFactory, metrics);
            final ServerCall.Listener<String> listener = interceptor.interceptCall(
                    call, telemetryHeaders("debug-correlation", VALID_TRACEPARENT), handler);

            listener.onMessage("request");
            listener.onComplete();
        } finally {
            loggerConfig.setLevel(previousLevel);
            loggerContext.updateLoggers();
        }
    }

    @Test
    void scopesServerResponseHeadersAndRestoresContextAfterNormalCallbacks() {
        final ServerCall<String, String> call = mock(ServerCall.class);
        when(call.getMethodDescriptor()).thenReturn(UNARY);
        final AtomicReference<Metadata> sentHeaders = new AtomicReference<>();
        final AtomicReference<ServerCall<String, String>> scopedCall = new AtomicReference<>();
        org.mockito.Mockito.doAnswer(invocation -> {
            sentHeaders.set(invocation.getArgument(0));
            return null;
        }).when(call).sendHeaders(org.mockito.ArgumentMatchers.any());
        final ServerCallHandler<String, String> handler = (serverCall, requestHeaders) -> {
            scopedCall.set(serverCall);
            serverCall.sendHeaders(null);
            return new ServerCall.Listener<>() {
                @Override
                public void onMessage(final String message) {
                    assertEquals("inbound", MDC.get(RpcTelemetryContext.MDC_CORRELATION));
                }

                @Override
                public void onComplete() {
                    assertEquals("inbound", MDC.get(RpcTelemetryContext.MDC_CORRELATION));
                }
            };
        };
        final GrpcServerTelemetryInterceptor interceptor = new GrpcServerTelemetryInterceptor(contextFactory, metrics);
        MDC.put("outer-context", "restore-me");
        final ServerCall.Listener<String> listener = interceptor.interceptCall(
                call, telemetryHeaders("inbound", VALID_TRACEPARENT), handler);
        listener.onMessage("request");
        listener.onHalfClose();
        listener.onReady();
        scopedCall.get().sendMessage("response");
        scopedCall.get().close(Status.OK, null);

        assertEquals(1.0, registry.get("grpc.transport.rpc.active")
                .tags("side", "server", "method", UNARY.getFullMethodName()).gauge().value());
        listener.onComplete();

        assertEquals("inbound", sentHeaders.get().get(RpcTelemetryContext.CORRELATION_KEY));
        assertEquals(VALID_TRACEPARENT, sentHeaders.get().get(RpcTelemetryContext.TRACE_KEY));
        assertEquals("restore-me", MDC.get("outer-context"));
        assertNull(MDC.get(RpcTelemetryContext.MDC_CORRELATION));
        assertEquals(0.0, registry.get("grpc.transport.rpc.active")
                .tags("side", "server", "method", UNARY.getFullMethodName()).gauge().value());
        assertEquals(1.0, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", "server", "method", UNARY.getFullMethodName(), "status", "ok")
                .counter().count());
    }

    @Test
    void recordsUnknownWhenServerHandlerCannotCreateAListener() {
        final ServerCall<String, String> call = mock(ServerCall.class);
        when(call.getMethodDescriptor()).thenReturn(UNARY);
        final GrpcServerTelemetryInterceptor interceptor = new GrpcServerTelemetryInterceptor(contextFactory, metrics);

        assertThrows(IllegalStateException.class, () -> interceptor.interceptCall(
                call,
                new Metadata(),
                (serverCall, headers) -> {
                    throw new IllegalStateException("handler setup failure");
                }));

        assertEquals(1.0, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", "server", "method", UNARY.getFullMethodName(), "status", "unknown")
                .counter().count());
    }

    @Test
    void recordsClientSetupFailuresAndCancellationExactlyOnce() {
        final GrpcClientTelemetryInterceptor interceptor = new GrpcClientTelemetryInterceptor(contextFactory, metrics);
        final ClientCall<String, String> startFailure = mock(ClientCall.class);
        doThrow(new IllegalStateException("start failure")).when(startFailure).start(any(), any());
        final ClientCall<String, String> startCall = interceptor.interceptCall(
                UNARY, CallOptions.DEFAULT, channelFor(startFailure));

        assertThrows(IllegalStateException.class, () -> startCall.start(new ClientCall.Listener<>() { }, new Metadata()));

        final ClientCall<String, String> sendFailure = mock(ClientCall.class);
        doThrow(new IllegalStateException("send failure")).when(sendFailure).sendMessage("request");
        final ClientCall<String, String> sendCall = interceptor.interceptCall(
                UNARY, CallOptions.DEFAULT, channelFor(sendFailure));
        sendCall.start(new ClientCall.Listener<>() { }, new Metadata());
        assertThrows(IllegalStateException.class, () -> sendCall.sendMessage("request"));

        final ClientCall<String, String> cancelledDelegate = mock(ClientCall.class);
        final AtomicReference<ClientCall.Listener<String>> cancelledListener = new AtomicReference<>();
        doAnswer(invocation -> {
            cancelledListener.set(invocation.getArgument(0));
            return null;
        }).when(cancelledDelegate).start(any(), any());
        final ClientCall<String, String> cancelled = interceptor.interceptCall(
                UNARY, CallOptions.DEFAULT, channelFor(cancelledDelegate));
        cancelled.start(new ClientCall.Listener<>() { }, new Metadata());
        cancelled.cancel("caller cancelled", null);
        cancelledListener.get().onClose(Status.CANCELLED, new Metadata());

        final Channel failingChannel = mock(Channel.class);
        when(failingChannel.newCall(UNARY, CallOptions.DEFAULT))
                .thenThrow(new IllegalStateException("channel setup failure"));
        assertThrows(IllegalStateException.class,
                () -> interceptor.interceptCall(UNARY, CallOptions.DEFAULT, failingChannel));

        assertEquals(2.0, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", "client", "method", UNARY.getFullMethodName(), "status", "unknown")
                .counter().count());
        assertEquals(1.0, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", "client", "method", UNARY.getFullMethodName(), "status", "cancelled")
                .counter().count());
    }

    @Test
    void preservesValidCallerMetadataAndFallsBackToInheritedOrGeneratedValues() {
        final GrpcClientTelemetryInterceptor interceptor = new GrpcClientTelemetryInterceptor(contextFactory, metrics);
        MDC.put(RpcTelemetryContext.MDC_CORRELATION, "inherited-id");
        MDC.put(RpcTelemetryContext.MDC_TRACEPARENT, VALID_TRACEPARENT);

        final Metadata explicitHeaders = telemetryHeaders("caller-id", OTHER_TRACEPARENT);
        final AtomicReference<Metadata> explicitOutgoing = new AtomicReference<>();
        final AtomicReference<ClientCall.Listener<String>> explicitListener = new AtomicReference<>();
        final ClientCall<String, String> explicitCall = startCapturingCall(
                interceptor, explicitHeaders, explicitOutgoing, explicitListener);
        assertEquals("caller-id", explicitOutgoing.get().get(RpcTelemetryContext.CORRELATION_KEY));
        assertEquals(OTHER_TRACEPARENT, explicitOutgoing.get().get(RpcTelemetryContext.TRACE_KEY));
        explicitListener.get().onClose(Status.OK, new Metadata());

        final Metadata invalidHeaders = telemetryHeaders("invalid id", "malformed");
        final AtomicReference<Metadata> inheritedOutgoing = new AtomicReference<>();
        final AtomicReference<ClientCall.Listener<String>> inheritedListener = new AtomicReference<>();
        final ClientCall<String, String> inheritedCall = startCapturingCall(
                interceptor, invalidHeaders, inheritedOutgoing, inheritedListener);
        assertEquals("inherited-id", inheritedOutgoing.get().get(RpcTelemetryContext.CORRELATION_KEY));
        assertEquals(VALID_TRACEPARENT, inheritedOutgoing.get().get(RpcTelemetryContext.TRACE_KEY));
        inheritedListener.get().onClose(Status.OK, new Metadata());

        MDC.remove(RpcTelemetryContext.MDC_CORRELATION);
        MDC.remove(RpcTelemetryContext.MDC_TRACEPARENT);
        final AtomicReference<Metadata> generatedOutgoing = new AtomicReference<>();
        final AtomicReference<ClientCall.Listener<String>> generatedListener = new AtomicReference<>();
        final ClientCall<String, String> generatedCall = startCapturingCall(
                interceptor, new Metadata(), generatedOutgoing, generatedListener);
        assertTrue(RpcTelemetryContext.acceptsCorrelationId(
                generatedOutgoing.get().get(RpcTelemetryContext.CORRELATION_KEY)));
        assertTrue(TraceParent.parse(generatedOutgoing.get().get(RpcTelemetryContext.TRACE_KEY)).isPresent());
        generatedListener.get().onClose(Status.OK, new Metadata());

        assertNotNull(explicitCall);
        assertNotNull(inheritedCall);
        assertNotNull(generatedCall);
        assertEquals(0.0, registry.get("grpc.transport.rpc.active")
                .tags("side", "client", "method", UNARY.getFullMethodName()).gauge().value());
    }

    @Test
    void propagatesTraceStateAcrossRealRpcAndRestoresMdcOnReusedServerWorker() throws Exception {
        final AtomicReference<String> receivedCorrelation = new AtomicReference<>();
        final AtomicReference<String> receivedTraceState = new AtomicReference<>();
        final AtomicReference<String> callbackMdcCorrelation = new AtomicReference<>();
        final AtomicReference<String> callbackWorkerMarker = new AtomicReference<>();
        final AtomicReference<String> trailersTraceState = new AtomicReference<>();
        final CountDownLatch completed = new CountDownLatch(1);
        rpcExecutor = Executors.newSingleThreadExecutor();
        rpcExecutor.submit(() -> MDC.put("worker-marker", "retained")).get(5, TimeUnit.SECONDS);

        final var definition = io.grpc.ServerServiceDefinition.builder(SERVICE)
                .addMethod(UNARY, ServerCalls.asyncUnaryCall((String request, StreamObserver<String> response) -> {
                    receivedCorrelation.set(RpcTelemetryContext.CONTEXT_KEY.get().correlationId());
                    receivedTraceState.set(RpcTelemetryContext.CONTEXT_KEY.get().traceState().value());
                    callbackMdcCorrelation.set(MDC.get(RpcTelemetryContext.MDC_CORRELATION));
                    callbackWorkerMarker.set(MDC.get("worker-marker"));
                    response.onNext("reply:" + request);
                    response.onCompleted();
                }))
                .build();
        final GrpcServerTelemetryInterceptor serverInterceptor =
                new GrpcServerTelemetryInterceptor(contextFactory, metrics);
        server = InProcessServerBuilder.forName("telemetry-state-worker")
                .executor(rpcExecutor)
                .addService(definition)
                .intercept(serverInterceptor)
                .build()
                .start();
        final Channel rawChannel = InProcessChannelBuilder.forName("telemetry-state-worker").directExecutor().build();
        final Channel interceptedChannel = io.grpc.ClientInterceptors.intercept(
                rawChannel, new GrpcClientTelemetryInterceptor(contextFactory, metrics));
        channel = (io.grpc.ManagedChannel) rawChannel;

        final Metadata headers = telemetryHeaders("real-rpc-id", VALID_TRACEPARENT);
        headers.put(RpcTelemetryContext.TRACE_STATE_KEY, "vendor=retained");
        final AtomicReference<Metadata> responseTrailers = new AtomicReference<>();
        final ClientCall<String, String> call = interceptedChannel.newCall(UNARY, CallOptions.DEFAULT);
        call.start(new ClientCall.Listener<>() {
            @Override
            public void onClose(final Status status, final Metadata trailers) {
                responseTrailers.set(trailers);
                completed.countDown();
            }
        }, headers);
        call.request(1);
        call.sendMessage("payload");
        call.halfClose();
        assertTrue(completed.await(5, TimeUnit.SECONDS));

        final List<String> workerContext = rpcExecutor.submit(() -> List.of(
                MDC.get("worker-marker"),
                String.valueOf(MDC.get(RpcTelemetryContext.MDC_CORRELATION)),
                String.valueOf(MDC.get(RpcTelemetryContext.MDC_TRACEPARENT)))).get(5, TimeUnit.SECONDS);
        assertEquals("real-rpc-id", receivedCorrelation.get());
        assertEquals("vendor=retained", receivedTraceState.get());
        assertEquals("real-rpc-id", callbackMdcCorrelation.get());
        assertEquals("retained", callbackWorkerMarker.get());
        assertEquals("vendor=retained", responseTrailers.get().get(RpcTelemetryContext.TRACE_STATE_KEY));
        assertEquals(List.of("retained", "null", "null"), workerContext);
        assertEquals(1.0, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", "client", "method", UNARY.getFullMethodName(), "status", "ok")
                .counter().count());
        assertEquals(1.0, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", "server", "method", UNARY.getFullMethodName(), "status", "ok")
                .counter().count());
    }

    @Test
    void doesNotMeasureUnstartedCallsAndUsesTheTerminalClientStatusAfterCancellation() {
        final GrpcClientTelemetryInterceptor interceptor = new GrpcClientTelemetryInterceptor(contextFactory, metrics);
        final ClientCall<String, String> unstartedDelegate = mock(ClientCall.class);
        doThrow(new IllegalStateException("call is not started")).when(unstartedDelegate)
                .sendMessage("before-start-fails");
        final ClientCall<String, String> unstarted = interceptor.interceptCall(
                UNARY, CallOptions.DEFAULT, channelFor(unstartedDelegate));
        unstarted.sendMessage("before-start-succeeds");
        assertThrows(IllegalStateException.class, () -> unstarted.sendMessage("before-start-fails"));
        assertNull(registry.find("grpc.transport.rpc.calls").counter());

        final ClientCall<String, String> delegate = mock(ClientCall.class);
        final AtomicReference<ClientCall.Listener<String>> listener = new AtomicReference<>();
        doAnswer(invocation -> {
            listener.set(invocation.getArgument(0));
            return null;
        }).when(delegate).start(any(), any());
        final ClientCall<String, String> call = interceptor.interceptCall(
                UNARY, CallOptions.DEFAULT, channelFor(delegate));
        call.start(new ClientCall.Listener<>() { }, new Metadata());
        assertThrows(IllegalStateException.class, () -> call.start(new ClientCall.Listener<>() { }, new Metadata()));
        call.cancel("cancellation requested", null);

        assertEquals(1.0, registry.get("grpc.transport.rpc.active")
                .tags("side", "client", "method", UNARY.getFullMethodName()).gauge().value());
        assertNull(registry.find("grpc.transport.rpc.outcomes").tags(
                "side", "client", "method", UNARY.getFullMethodName(), "status", "cancelled").counter());

        listener.get().onClose(Status.UNAVAILABLE, new Metadata());
        assertEquals(0.0, registry.get("grpc.transport.rpc.active")
                .tags("side", "client", "method", UNARY.getFullMethodName()).gauge().value());
        assertEquals(1.0, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", "client", "method", UNARY.getFullMethodName(), "status", "unavailable")
                .counter().count());
        assertNull(registry.find("grpc.transport.rpc.outcomes").tags(
                "side", "client", "method", UNARY.getFullMethodName(), "status", "cancelled").counter());
    }

    @Test
    void handlesCancellationWithoutDoubleCountingAndSupportsSpringBeanAssembly() {
        final GrpcTransportTelemetryConfiguration configuration = new GrpcTransportTelemetryConfiguration();
        final SimpleMeterRegistry configuredRegistry = new SimpleMeterRegistry();
        final GrpcTransportMetrics configuredMetrics = configuration.grpcTransportMetrics(configuredRegistry);
        final TelemetryContextFactory configuredFactory = configuration.telemetryContextFactory();
        assertNotNull(configuration.grpcClientTelemetryInterceptor(configuredFactory, configuredMetrics));
        assertNotNull(configuration.grpcServerTelemetryInterceptor(configuredFactory, configuredMetrics));
        configuredRegistry.close();

        final ServerCall<String, String> call = mock(ServerCall.class);
        when(call.getMethodDescriptor()).thenReturn(UNARY);
        final GrpcServerTelemetryInterceptor interceptor = new GrpcServerTelemetryInterceptor(contextFactory, metrics);
        final ServerCall.Listener<String> listener = interceptor.interceptCall(
                call, new Metadata(), (serverCall, headers) -> new ServerCall.Listener<>() { });
        listener.onCancel();
        assertEquals(1.0, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", "server", "method", UNARY.getFullMethodName(), "status", "cancelled")
                .counter().count());
    }

    @Test
    void recordsServerCancellationAtTerminalCallbackEvenAfterCloseWasRequested() {
        final ServerCall<String, String> call = mock(ServerCall.class);
        when(call.getMethodDescriptor()).thenReturn(UNARY);
        final AtomicReference<ServerCall<String, String>> scopedCall = new AtomicReference<>();
        final ServerCall.Listener<String> listener = new GrpcServerTelemetryInterceptor(contextFactory, metrics)
                .interceptCall(call, new Metadata(), (serverCall, headers) -> {
                    scopedCall.set(serverCall);
                    return new ServerCall.Listener<>() { };
                });

        scopedCall.get().close(Status.OK, new Metadata());
        assertEquals(1.0, registry.get("grpc.transport.rpc.active")
                .tags("side", "server", "method", UNARY.getFullMethodName()).gauge().value());
        listener.onCancel();

        assertEquals(0.0, registry.get("grpc.transport.rpc.active")
                .tags("side", "server", "method", UNARY.getFullMethodName()).gauge().value());
        assertEquals(1.0, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", "server", "method", UNARY.getFullMethodName(), "status", "cancelled")
                .counter().count());
        assertNull(registry.find("grpc.transport.rpc.outcomes").tags(
                "side", "server", "method", UNARY.getFullMethodName(), "status", "ok").counter());
    }

    @Test
    void recordsUnknownWhenServerTerminalCallbackHasNoCloseStatus() {
        final ServerCall<String, String> call = mock(ServerCall.class);
        when(call.getMethodDescriptor()).thenReturn(UNARY);
        final ServerCall.Listener<String> listener = new GrpcServerTelemetryInterceptor(contextFactory, metrics)
                .interceptCall(call, new Metadata(), (serverCall, headers) -> new ServerCall.Listener<>() { });

        listener.onComplete();

        assertEquals(0.0, registry.get("grpc.transport.rpc.active")
                .tags("side", "server", "method", UNARY.getFullMethodName()).gauge().value());
        assertEquals(1.0, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", "server", "method", UNARY.getFullMethodName(), "status", "unknown")
                .counter().count());
    }

    @Test
    void recordsInternalWhenServerTransportCannotCloseTheCall() {
        final ServerCall<String, String> call = mock(ServerCall.class);
        when(call.getMethodDescriptor()).thenReturn(UNARY);
        doThrow(new IllegalStateException("close failure")).when(call).close(any(), any());
        final AtomicReference<ServerCall<String, String>> scopedCall = new AtomicReference<>();
        new GrpcServerTelemetryInterceptor(contextFactory, metrics).interceptCall(
                call,
                new Metadata(),
                (serverCall, headers) -> {
                    scopedCall.set(serverCall);
                    return new ServerCall.Listener<>() { };
                });

        assertThrows(IllegalStateException.class, () -> scopedCall.get().close(Status.OK, new Metadata()));

        assertEquals(0.0, registry.get("grpc.transport.rpc.active")
                .tags("side", "server", "method", UNARY.getFullMethodName()).gauge().value());
        assertEquals(1.0, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", "server", "method", UNARY.getFullMethodName(), "status", "internal")
                .counter().count());
    }

    private CallResult invoke(
            final MethodDescriptor<String, String> method,
            final String request,
            final AtomicReference<String> callbackMdcCorrelation) throws InterruptedException {
        final ClientCall<String, String> call = channel.newCall(method, CallOptions.DEFAULT);
        final ResponseCapture capture = new ResponseCapture(callbackMdcCorrelation);
        call.start(capture, new Metadata());
        call.request(2);
        call.sendMessage(request);
        call.halfClose();
        assertTrue(capture.await());
        return new CallResult(List.copyOf(capture.messages), capture.headers.get(), capture.status.get());
    }

    private static Channel channelFor(final ClientCall<String, String> delegate) {
        final Channel channel = mock(Channel.class);
        when(channel.newCall(UNARY, CallOptions.DEFAULT)).thenReturn(delegate);
        return channel;
    }

    private ClientCall<String, String> startCapturingCall(
            final GrpcClientTelemetryInterceptor interceptor,
            final Metadata requestHeaders,
            final AtomicReference<Metadata> outboundHeaders,
            final AtomicReference<ClientCall.Listener<String>> listenerReference) {
        final ClientCall<String, String> delegate = mock(ClientCall.class);
        doAnswer(invocation -> {
            listenerReference.set(invocation.getArgument(0));
            outboundHeaders.set(invocation.getArgument(1));
            return null;
        }).when(delegate).start(any(), any());
        final ClientCall<String, String> call = interceptor.interceptCall(UNARY, CallOptions.DEFAULT, channelFor(delegate));
        call.start(new ClientCall.Listener<>() { }, requestHeaders);
        return call;
    }

    private static void captureServerContext(
            final AtomicReference<String> correlation,
            final AtomicReference<String> trace,
            final AtomicReference<String> mdcCorrelation) {
        final RpcTelemetryContext context = RpcTelemetryContext.CONTEXT_KEY.get();
        assertNotNull(context);
        correlation.set(context.correlationId());
        trace.set(context.traceParent().value());
        mdcCorrelation.set(MDC.get(RpcTelemetryContext.MDC_CORRELATION));
    }

    private void assertRpcMeters(final String side, final MethodDescriptor<String, String> method, final double expected) {
        assertEquals(expected, registry.get("grpc.transport.rpc.calls")
                .tags("side", side, "method", method.getFullMethodName()).counter().count());
        assertEquals(expected, registry.get("grpc.transport.rpc.outcomes")
                .tags("side", side, "method", method.getFullMethodName(), "status", "ok").counter().count());
        assertEquals(expected, registry.get("grpc.transport.rpc.messages")
                .tags("side", side, "method", method.getFullMethodName(), "direction", "request").counter().count());
        assertEquals(expected, registry.get("grpc.transport.rpc.messages")
                .tags("side", side, "method", method.getFullMethodName(), "direction", "response").counter().count());
        assertEquals(1L, registry.get("grpc.transport.rpc.duration")
                .tags("side", side, "method", method.getFullMethodName(), "status", "ok").timer().count());
    }

    private static Metadata telemetryHeaders(final String correlationId, final String traceParent) {
        final Metadata headers = new Metadata();
        headers.put(RpcTelemetryContext.CORRELATION_KEY, correlationId);
        headers.put(RpcTelemetryContext.TRACE_KEY, traceParent);
        return headers;
    }

    private static MethodDescriptor<String, String> method(
            final String methodName, final MethodDescriptor.MethodType type) {
        return MethodDescriptor.<String, String>newBuilder()
                .setType(type)
                .setFullMethodName(MethodDescriptor.generateFullMethodName(SERVICE, methodName))
                .setRequestMarshaller(STRING_MARSHALLER)
                .setResponseMarshaller(STRING_MARSHALLER)
                .build();
    }

    private record CallResult(List<String> messages, Metadata headers, Status status) { }

    private static final class ResponseCapture extends ClientCall.Listener<String> {

        private final CountDownLatch closed = new CountDownLatch(1);
        private final AtomicReference<String> callbackMdcCorrelation;
        private final AtomicReference<Metadata> headers = new AtomicReference<>();
        private final AtomicReference<Status> status = new AtomicReference<>();
        private final java.util.concurrent.CopyOnWriteArrayList<String> messages = new java.util.concurrent.CopyOnWriteArrayList<>();

        private ResponseCapture(final AtomicReference<String> callbackMdcCorrelation) {
            this.callbackMdcCorrelation = callbackMdcCorrelation;
        }

        @Override
        public void onHeaders(final Metadata responseHeaders) {
            headers.set(responseHeaders);
        }

        @Override
        public void onMessage(final String message) {
            callbackMdcCorrelation.set(MDC.get(RpcTelemetryContext.MDC_CORRELATION));
            messages.add(message);
        }

        @Override
        public void onClose(final Status responseStatus, final Metadata trailers) {
            status.set(responseStatus);
            closed.countDown();
        }

        private boolean await() throws InterruptedException {
            return closed.await(2, TimeUnit.SECONDS);
        }
    }
}