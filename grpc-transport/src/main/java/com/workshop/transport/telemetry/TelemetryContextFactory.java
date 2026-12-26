package com.workshop.transport.telemetry;

import io.grpc.Metadata;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;

/**
 * Creates safe correlation contexts from untrusted metadata or the current gRPC/MDC scope.
 */
public final class TelemetryContextFactory {

    private final SecureRandom secureRandom;

    /**
     * Creates a thread-safe factory backed by a cryptographically strong trace identifier source.
     */
    public TelemetryContextFactory() {
        this(new SecureRandom());
    }

    /**
     * Creates a context factory with the supplied thread-safe random source.
     *
     * @param secureRandom source for trace and span identifiers
     */
    public TelemetryContextFactory(final SecureRandom secureRandom) {
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom must not be null");
    }

    /**
     * Builds a context from inbound headers, replacing absent or malformed values safely.
     *
     * @param headers inbound gRPC metadata
     * @return validated context memento
     */
    public RpcTelemetryContext fromHeaders(final Metadata headers) {
        Objects.requireNonNull(headers, "headers must not be null");
        final String traceHeader = headers.get(RpcTelemetryContext.TRACE_KEY);
        final TraceParent parsedTraceParent = TraceParent.parse(traceHeader).orElse(null);
        final TraceParent traceParent = parsedTraceParent == null ? newTraceParent() : parsedTraceParent;
        final TraceState traceState = parsedTraceParent == null
                ? TraceState.empty()
                : TraceState.parse(headers.get(RpcTelemetryContext.TRACE_STATE_KEY)).orElseGet(TraceState::empty);
        return create(headers.get(RpcTelemetryContext.CORRELATION_KEY), traceParent, traceState);
    }

    /**
     * Reuses an enclosing RPC context or the current MDC values for a downstream call.
     *
     * @return validated context memento
     */
    public RpcTelemetryContext current() {
        final RpcTelemetryContext current = RpcTelemetryContext.CONTEXT_KEY.get();
        return current != null
                ? current
                : create(
                        MDC.get(RpcTelemetryContext.MDC_CORRELATION),
                        TraceParent.parse(MDC.get(RpcTelemetryContext.MDC_TRACEPARENT)).orElseGet(this::newTraceParent),
                        TraceState.empty());
    }

    /**
     * Selects safe outbound metadata, giving valid caller-provided values precedence over inherited context.
     *
     * @param headers caller-supplied outbound metadata
     * @return validated context memento for this RPC
     */
    public RpcTelemetryContext forOutbound(final Metadata headers) {
        Objects.requireNonNull(headers, "headers must not be null");
        final RpcTelemetryContext inherited = current();
        final String callerCorrelation = headers.get(RpcTelemetryContext.CORRELATION_KEY);
        final String callerTrace = headers.get(RpcTelemetryContext.TRACE_KEY);
        final String correlationId = RpcTelemetryContext.acceptsCorrelationId(callerCorrelation)
                ? callerCorrelation
                : inherited.correlationId();
        final TraceParent traceParent = TraceParent.parse(callerTrace).orElse(null);
        return traceParent == null
                ? new RpcTelemetryContext(correlationId, inherited.traceParent(), inherited.traceState())
                : new RpcTelemetryContext(
                        correlationId,
                        traceParent,
                        TraceState.parse(headers.get(RpcTelemetryContext.TRACE_STATE_KEY))
                                .orElseGet(TraceState::empty));
    }

    private RpcTelemetryContext create(
            final String correlationId, final TraceParent traceParent, final TraceState traceState) {
        final String safeCorrelationId = RpcTelemetryContext.acceptsCorrelationId(correlationId)
                ? correlationId
                : UUID.randomUUID().toString();
        return new RpcTelemetryContext(safeCorrelationId, traceParent, traceState);
    }

    private TraceParent newTraceParent() {
        final byte[] traceId = new byte[16];
        final byte[] spanId = new byte[8];
        secureRandom.nextBytes(traceId);
        secureRandom.nextBytes(spanId);
        traceId[0] |= 1;
        spanId[0] |= 1;
        return new TraceParent("00-" + HexFormat.of().formatHex(traceId) + "-" + HexFormat.of().formatHex(spanId) + "-01");
    }
}