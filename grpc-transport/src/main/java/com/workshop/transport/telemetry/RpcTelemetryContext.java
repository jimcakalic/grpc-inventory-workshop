package com.workshop.transport.telemetry;

import io.grpc.Context;
import io.grpc.Metadata;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Immutable correlation, trace parent, and vendor state shared between gRPC metadata and callbacks.
 */
public record RpcTelemetryContext(String correlationId, TraceParent traceParent, TraceState traceState) {

    /** Lowercase gRPC metadata key carrying the logical correlation identifier. */
    public static final Metadata.Key<String> CORRELATION_KEY =
            Metadata.Key.of("correlation-id", Metadata.ASCII_STRING_MARSHALLER);
    /** Standard W3C trace context metadata key. */
    public static final Metadata.Key<String> TRACE_KEY =
            Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER);
    /** Standard W3C vendor trace-state metadata key. */
    public static final Metadata.Key<String> TRACE_STATE_KEY =
            Metadata.Key.of("tracestate", Metadata.ASCII_STRING_MARSHALLER);
    /** gRPC context key used to propagate this memento through nested calls. */
    public static final Context.Key<RpcTelemetryContext> CONTEXT_KEY = Context.key("workshop-rpc-telemetry");
    /** SLF4J MDC key for the correlation identifier. */
    public static final String MDC_CORRELATION = "correlationId";
    /** SLF4J MDC key for the W3C trace parent. */
    public static final String MDC_TRACEPARENT = "traceparent";

    private static final Pattern CORRELATION_ID = Pattern.compile("[A-Za-z0-9._-]{1,128}");

    /**
     * Enforces safe, bounded correlation data and a valid traceparent before context propagation.
     *
     * @param correlationId validated correlation identifier
     * @param traceParent validated trace context
     * @param traceState validated vendor state associated with the trace parent
     */
    public RpcTelemetryContext {
        Objects.requireNonNull(correlationId, "correlationId must not be null");
        Objects.requireNonNull(traceParent, "traceParent must not be null");
        Objects.requireNonNull(traceState, "traceState must not be null");
        if (!CORRELATION_ID.matcher(correlationId).matches()) {
            throw new IllegalArgumentException("correlationId must contain 1 to 128 safe characters");
        }
    }

    /**
     * Creates a context without vendor trace state.
     *
     * @param correlationId validated correlation identifier
     * @param traceParent validated trace context
     */
    public RpcTelemetryContext(final String correlationId, final TraceParent traceParent) {
        this(correlationId, traceParent, TraceState.empty());
    }

    /**
     * Tests whether an external correlation header is safe to retain.
     *
     * @param value untrusted metadata value
     * @return true when it is safe for MDC and propagation
     */
    public static boolean acceptsCorrelationId(final String value) {
        return value != null && CORRELATION_ID.matcher(value).matches();
    }
}