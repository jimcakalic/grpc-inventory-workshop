package com.workshop.transport.telemetry;

import java.util.Map;
import org.slf4j.MDC;

/**
 * Temporarily binds RPC correlation values and restores the callback thread's complete prior MDC state on close.
 */
final class MdcScope implements AutoCloseable {

    private final Map<String, String> previous;

    /**
     * Binds the supplied validated RPC context to the current thread.
     *
     * @param context context values to expose to logging callbacks
     */
    public MdcScope(final RpcTelemetryContext context) {
        previous = MDC.getCopyOfContextMap();
        MDC.put(RpcTelemetryContext.MDC_CORRELATION, context.correlationId());
        MDC.put(RpcTelemetryContext.MDC_TRACEPARENT, context.traceParent().value());
    }

    /**
     * Restores all MDC entries as they were before this RPC callback began.
     */
    @Override
    public void close() {
        MDC.clear();
        if (previous != null) {
            MDC.setContextMap(previous);
        }
    }
}