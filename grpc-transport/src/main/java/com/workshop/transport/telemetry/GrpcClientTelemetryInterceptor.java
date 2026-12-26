package com.workshop.transport.telemetry;

import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall;
import io.grpc.ForwardingClientCallListener;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Adds correlation headers to every outbound RPC and restores telemetry MDC around client callbacks.
 */
public final class GrpcClientTelemetryInterceptor implements ClientInterceptor {

    private final TelemetryContextFactory contextFactory;
    private final GrpcTransportMetrics metrics;

    /**
     * Creates a reusable client interceptor with shared context and SLI collaborators.
     *
     * @param contextFactory safe correlation context creator
     * @param metrics transport SLI recorder
     */
    public GrpcClientTelemetryInterceptor(
            final TelemetryContextFactory contextFactory, final GrpcTransportMetrics metrics) {
        this.contextFactory = Objects.requireNonNull(contextFactory, "contextFactory must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
    }

    /**
     * Propagates trace headers and instruments a unary or streaming call.
     *
     * @param method gRPC method descriptor
     * @param callOptions caller options
     * @param next next channel in the interceptor chain
     * @param <Q> request message type
     * @param <S> response message type
     * @return instrumented client call
     */
    @Override
    @SuppressWarnings("PMD.LawOfDemeter")
    public <Q, S> ClientCall<Q, S> interceptCall(
            final MethodDescriptor<Q, S> method,
            final CallOptions callOptions,
            final Channel next) {
        Objects.requireNonNull(method, "method must not be null");
        Objects.requireNonNull(callOptions, "callOptions must not be null");
        Objects.requireNonNull(next, "next channel must not be null");
        final AtomicReference<RpcTelemetryContext> contextRef = new AtomicReference<>();
        final AtomicReference<GrpcTransportMetrics.RpcMeasurement> measurementRef = new AtomicReference<>();
        final AtomicBoolean startAttempted = new AtomicBoolean();
        final ClientCall<Q, S> delegate = next.newCall(method, callOptions);
        return new ForwardingClientCall.SimpleForwardingClientCall<>(delegate) {

            @Override
            public void start(final Listener<S> responseListener, final Metadata headers) {
                if (!startAttempted.compareAndSet(false, true)) {
                    throw new IllegalStateException("Client call has already been started");
                }
                final GrpcTransportMetrics.RpcMeasurement measurement = metrics.startRpc(
                        "client", method.getFullMethodName(), method.getType() != MethodDescriptor.MethodType.UNARY);
                measurementRef.set(measurement);
                boolean callStarted = false;
                try {
                    final Metadata outgoingHeaders = Objects.requireNonNull(headers, "headers must not be null");
                    final RpcTelemetryContext telemetryContext = contextFactory.forOutbound(outgoingHeaders);
                    contextRef.set(telemetryContext);
                    final TelemetryScope scope = new TelemetryScope(telemetryContext);
                    outgoingHeaders.discardAll(RpcTelemetryContext.CORRELATION_KEY);
                    outgoingHeaders.discardAll(RpcTelemetryContext.TRACE_KEY);
                    outgoingHeaders.discardAll(RpcTelemetryContext.TRACE_STATE_KEY);
                    outgoingHeaders.put(RpcTelemetryContext.CORRELATION_KEY, telemetryContext.correlationId());
                    outgoingHeaders.put(RpcTelemetryContext.TRACE_KEY, telemetryContext.traceParent().value());
                    if (!telemetryContext.traceState().value().isEmpty()) {
                        outgoingHeaders.put(RpcTelemetryContext.TRACE_STATE_KEY, telemetryContext.traceState().value());
                    }
                    final Listener<S> scopedListener = new ForwardingClientCallListener
                            .SimpleForwardingClientCallListener<>(responseListener) {

                                @Override
                                public void onHeaders(final Metadata responseHeaders) {
                                    scope.run(() -> super.onHeaders(responseHeaders));
                                }

                                @Override
                                public void onMessage(final S message) {
                                    measurement.recordResponse();
                                    scope.run(() -> super.onMessage(message));
                                }

                                @Override
                                public void onClose(final Status status, final Metadata trailers) {
                                    try {
                                        scope.run(() -> super.onClose(status, trailers));
                                    } finally {
                                        measurement.complete(status.getCode());
                                    }
                                }

                                @Override
                                public void onReady() {
                                    scope.run(super::onReady);
                                }
                            };
                    scope.run(() -> super.start(scopedListener, outgoingHeaders));
                    callStarted = true;
                } finally {
                    if (!callStarted) {
                        measurement.complete(Status.Code.UNKNOWN);
                    }
                }
            }

            @Override
            public void sendMessage(final Q message) {
                final GrpcTransportMetrics.RpcMeasurement measurement = measurementRef.get();
                if (measurement != null) {
                    measurement.recordRequest();
                }
                boolean messageSent = false;
                try {
                    runInScope(contextRef.get(), () -> super.sendMessage(message));
                    messageSent = true;
                } finally {
                    if (!messageSent && measurement != null) {
                        measurement.complete(Status.Code.UNKNOWN);
                    }
                }
            }

            @Override
            public void cancel(final String message, final Throwable cause) {
                runInScope(contextRef.get(), () -> super.cancel(message, cause));
            }
        };
    }

    private static void runInScope(final RpcTelemetryContext telemetryContext, final Runnable callback) {
        if (telemetryContext == null) {
            callback.run();
        } else {
            new TelemetryScope(telemetryContext).run(callback);
        }
    }
}