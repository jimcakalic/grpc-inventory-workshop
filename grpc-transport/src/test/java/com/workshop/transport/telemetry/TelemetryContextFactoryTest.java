package com.workshop.transport.telemetry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.grpc.Context;
import io.grpc.Metadata;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class TelemetryContextFactoryTest {

    private static final String VALID_TRACEPARENT =
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void suppliesValidFallbackIdentifiersForMissingAndMalformedHeaders() {
        final TelemetryContextFactory factory = new TelemetryContextFactory();
        final Metadata absent = new Metadata();
        final Metadata malformed = new Metadata();
        malformed.put(RpcTelemetryContext.CORRELATION_KEY, "not safe / for mdc");
        malformed.put(RpcTelemetryContext.TRACE_KEY, "broken");

        final RpcTelemetryContext generated = factory.fromHeaders(absent);
        final RpcTelemetryContext sanitized = factory.fromHeaders(malformed);

        assertNotNull(UUID.fromString(generated.correlationId()));
        assertNotNull(TraceParent.parse(generated.traceParent().value()).orElseThrow());
        assertNotNull(UUID.fromString(sanitized.correlationId()));
        assertNotNull(TraceParent.parse(sanitized.traceParent().value()).orElseThrow());
        assertThrows(NullPointerException.class, () -> factory.fromHeaders(null));
        assertThrows(NullPointerException.class, () -> new TelemetryContextFactory(null));
    }

    @Test
    void retainsValidHeadersAndPrefersEnclosingGrpcContextOverMdc() {
        final TelemetryContextFactory factory = new TelemetryContextFactory();
        final Metadata headers = new Metadata();
        headers.put(RpcTelemetryContext.CORRELATION_KEY, "workshop-7");
        headers.put(RpcTelemetryContext.TRACE_KEY, VALID_TRACEPARENT);
        final RpcTelemetryContext fromHeaders = factory.fromHeaders(headers);
        final RpcTelemetryContext enclosing = new RpcTelemetryContext("nested-call", new TraceParent(VALID_TRACEPARENT));
        final Context context = Context.current().withValue(RpcTelemetryContext.CONTEXT_KEY, enclosing);
        final Context previous = context.attach();
        try {
            MDC.put(RpcTelemetryContext.MDC_CORRELATION, "mdc-call");
            assertEquals("workshop-7", fromHeaders.correlationId());
            assertEquals(VALID_TRACEPARENT, fromHeaders.traceParent().value());
            assertEquals(enclosing, factory.current());
        } finally {
            context.detach(previous);
        }
    }

    @Test
    void readsAndSanitizesCurrentMdcWhenNoGrpcContextExists() {
        final TelemetryContextFactory factory = new TelemetryContextFactory();
        MDC.put(RpcTelemetryContext.MDC_CORRELATION, "dashboard-request");
        MDC.put(RpcTelemetryContext.MDC_TRACEPARENT, VALID_TRACEPARENT);

        final RpcTelemetryContext fromMdc = factory.current();

        assertEquals("dashboard-request", fromMdc.correlationId());
        assertEquals(VALID_TRACEPARENT, fromMdc.traceParent().value());
        MDC.put(RpcTelemetryContext.MDC_CORRELATION, "invalid id");
        MDC.put(RpcTelemetryContext.MDC_TRACEPARENT, "malformed");
        final RpcTelemetryContext fallback = factory.current();
        assertTrue(fallback.correlationId().matches("[0-9a-f-]{36}"));
        assertNotNull(TraceParent.parse(fallback.traceParent().value()).orElse(null));
    }

    @Test
    void keepsTraceStateWithItsTraceParentAndDropsMalformedOrUnpairedState() {
        final TelemetryContextFactory factory = new TelemetryContextFactory();
        final Metadata valid = new Metadata();
        valid.put(RpcTelemetryContext.CORRELATION_KEY, "trace-state-request");
        valid.put(RpcTelemetryContext.TRACE_KEY, VALID_TRACEPARENT);
        valid.put(RpcTelemetryContext.TRACE_STATE_KEY, "vendor=value");
        final RpcTelemetryContext inbound = factory.fromHeaders(valid);
        assertEquals("vendor=value", inbound.traceState().value());

        final Metadata malformedState = new Metadata();
        malformedState.put(RpcTelemetryContext.TRACE_KEY, VALID_TRACEPARENT);
        malformedState.put(RpcTelemetryContext.TRACE_STATE_KEY, "not-a-member");
        assertEquals("", factory.fromHeaders(malformedState).traceState().value());

        final Metadata malformedTrace = new Metadata();
        malformedTrace.put(RpcTelemetryContext.TRACE_KEY, "malformed");
        malformedTrace.put(RpcTelemetryContext.TRACE_STATE_KEY, "vendor=unrelated");
        assertEquals("", factory.fromHeaders(malformedTrace).traceState().value());

        final Context previousContext = Context.current().withValue(RpcTelemetryContext.CONTEXT_KEY, inbound);
        final Context previous = previousContext.attach();
        try {
            final Metadata explicitTrace = new Metadata();
            explicitTrace.put(RpcTelemetryContext.TRACE_KEY, OTHER_TRACEPARENT);
            assertEquals("", factory.forOutbound(explicitTrace).traceState().value());

            final Metadata explicitState = new Metadata();
            explicitState.put(RpcTelemetryContext.TRACE_KEY, OTHER_TRACEPARENT);
            explicitState.put(RpcTelemetryContext.TRACE_STATE_KEY, "other=value");
            assertEquals("other=value", factory.forOutbound(explicitState).traceState().value());

            final Metadata inheritTrace = new Metadata();
            assertEquals(inbound, factory.forOutbound(inheritTrace));
        } finally {
            previousContext.detach(previous);
        }
    }

    private static final String OTHER_TRACEPARENT =
            "00-1234567890abcdef1234567890abcdef-1234567890abcdef-01";
}