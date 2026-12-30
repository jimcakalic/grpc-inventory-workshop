package com.workshop.transport.telemetry;

import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.ForwardingServerCall;
import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Extracts safe inbound correlation context and binds/restores it around every server RPC callback.
 */
public final class GrpcServerTelemetryInterceptor implements ServerInterceptor {

    private static final Logger LOG = LoggerFactory.getLogger(GrpcServerTelemetryInterceptor.class);

    private final TelemetryContextFactory contextFactory;
    private final GrpcTransportMetrics metrics;

    /**
     * Creates a reusable server interceptor with shared context and SLI collaborators.
     *
     * @param contextFactory safe correlation context creator
     * @param metrics transport SLI recorder
     */
    public GrpcServerTelemetryInterceptor(
            final TelemetryContextFactory contextFactory, final GrpcTransportMetrics metrics) {
        this.contextFactory = Objects.requireNonNull(contextFactory, "contextFactory must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
    }

    /**
     * Installs telemetry context for a unary or streaming server call.
     *
     * @param call server call
     * @param headers inbound metadata
     * @param next service handler
     * @param <Q> request message type
     * @param <S> response message type
     * @return listener that scopes every callback
     */
    @Override
    public <Q, S> ServerCall.Listener<Q> interceptCall(
            final ServerCall<Q, S> call,
            final Metadata headers,
            final ServerCallHandler<Q, S> next) {
        Objects.requireNonNull(call, "call must not be null");
        Objects.requireNonNull(headers, "headers must not be null");
        Objects.requireNonNull(next, "next handler must not be null");
        final RpcTelemetryContext telemetryContext = contextFactory.fromHeaders(headers);
        final TelemetryScope scope = new TelemetryScope(telemetryContext);
        final GrpcTransportMetrics.RpcMeasurement measurement =
                metrics.startRpc(
                        "server",
                        methodName(call),
                        isStreamingCall(call));
        final AtomicReference<Status.Code> closeStatus = new AtomicReference<>();
        final ServerCall<Q, S> scopedCall = new ForwardingServerCall
                .SimpleForwardingServerCall<>(call) {

                    @Override
                    public void sendHeaders(final Metadata responseHeaders) {
                        final Metadata outgoingHeaders = responseHeaders == null ? new Metadata() : responseHeaders;
                        addTelemetryHeaders(outgoingHeaders, telemetryContext);
                        scope.run(() -> super.sendHeaders(outgoingHeaders));
                    }

                    @Override
                    public void sendMessage(final S message) {
                        measurement.recordResponse();
                        scope.run(() -> super.sendMessage(message));
                    }

                    @Override
                    public void close(final Status status, final Metadata trailers) {
                        final Metadata outgoingTrailers = trailers == null ? new Metadata() : trailers;
                        addTelemetryHeaders(outgoingTrailers, telemetryContext);
                        closeStatus.set(status.getCode());
                        try {
                            scope.run(() -> super.close(status, outgoingTrailers));
                        } catch (IllegalStateException failure) {
                            measurement.complete(Status.Code.INTERNAL);
                            throw failure;
                        }
                    }
                };
        final AtomicReference<ServerCall.Listener<Q>> listener = new AtomicReference<>();
        boolean listenerCreated = false;
        try {
            final Context grpcContext = Context.current().withValue(RpcTelemetryContext.CONTEXT_KEY, telemetryContext);
            scope.run(() -> listener.set(Contexts.interceptCall(grpcContext, scopedCall, headers, next)));
            final ServerCall.Listener<Q> delegate = Objects.requireNonNull(listener.get(), "listener must not be null");
            final ServerCall.Listener<Q> scopedListener =
                    new ForwardingServerCallListener.SimpleForwardingServerCallListener<>(delegate) {

                @Override
                public void onMessage(final Q message) {
                    measurement.recordRequest();
                    invoke(scope, measurement, () -> {
                        if (LOG.isDebugEnabled()) {
                            LOG.debug("gRPC request callback method={} correlationId={} traceparent={}",
                                    methodName(call),
                                    MDC.get(RpcTelemetryContext.MDC_CORRELATION),
                                    MDC.get(RpcTelemetryContext.MDC_TRACEPARENT));
                        }
                        super.onMessage(message);
                    });
                }

                @Override
                public void onHalfClose() {
                    invoke(scope, measurement, super::onHalfClose);
                }

                @Override
                public void onCancel() {
                    try {
                        invoke(scope, measurement, super::onCancel);
                    } finally {
                        measurement.complete(Status.Code.CANCELLED);
                    }
                }

                @Override
                public void onComplete() {
                    try {
                        invoke(scope, measurement, super::onComplete);
                    } finally {
                        final Status.Code completedStatus = closeStatus.get();
                        measurement.complete(completedStatus == null ? Status.Code.UNKNOWN : completedStatus);
                    }
                }

                @Override
                public void onReady() {
                    invoke(scope, measurement, super::onReady);
                }
            };
            listenerCreated = true;
            return scopedListener;
        } finally {
            if (!listenerCreated) {
                measurement.complete(Status.Code.UNKNOWN);
            }
        }
    }

    private static void addTelemetryHeaders(final Metadata headers, final RpcTelemetryContext context) {
        headers.discardAll(RpcTelemetryContext.CORRELATION_KEY);
        headers.discardAll(RpcTelemetryContext.TRACE_KEY);
        headers.discardAll(RpcTelemetryContext.TRACE_STATE_KEY);
        headers.put(RpcTelemetryContext.CORRELATION_KEY, context.correlationId());
        headers.put(RpcTelemetryContext.TRACE_KEY, context.traceParent().value());
        if (!context.traceState().value().isEmpty()) {
            headers.put(RpcTelemetryContext.TRACE_STATE_KEY, context.traceState().value());
        }
    }

    private static void invoke(
            final TelemetryScope scope,
            final GrpcTransportMetrics.RpcMeasurement measurement,
            final Runnable callback) {
        boolean callbackCompleted = false;
        try {
            scope.run(callback);
            callbackCompleted = true;
        } finally {
            if (!callbackCompleted) {
                measurement.complete(Status.Code.INTERNAL);
            }
        }
    }

    /**
     * Determines whether the active RPC streams messages through the gRPC call boundary.
     *
     * @param call active server call
     * @return true when the method is client-, server-, or bidirectional-streaming
     */
    @SuppressWarnings("PMD.LawOfDemeter")
    private static boolean isStreamingCall(final ServerCall<?, ?> call) {
        return call.getMethodDescriptor().getType() != MethodDescriptor.MethodType.UNARY;
    }

    /**
     * Reads the method name through the gRPC call boundary where that transport metadata is exposed.
     *
     * @param call active server call
     * @return fully qualified gRPC method name
     */
    @SuppressWarnings("PMD.LawOfDemeter")
    private static String methodName(final ServerCall<?, ?> call) {
        return call.getMethodDescriptor().getFullMethodName();
    }
}