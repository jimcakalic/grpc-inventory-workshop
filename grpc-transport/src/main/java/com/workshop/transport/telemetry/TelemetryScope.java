package com.workshop.transport.telemetry;

import io.grpc.Context;
import java.util.Objects;

/**
 * Re-enters a captured gRPC context and binds its MDC values for one callback, with unconditional thread cleanup.
 */
final class TelemetryScope {

    private final RpcTelemetryContext telemetryContext;
    private final Context grpcContext;

    /**
     * Captures the active gRPC context and associates the validated telemetry memento.
     *
     * @param telemetryContext correlation data for callbacks
     */
    public TelemetryScope(final RpcTelemetryContext telemetryContext) {
        this.telemetryContext = Objects.requireNonNull(telemetryContext, "telemetryContext must not be null");
        grpcContext = Context.current().withValue(RpcTelemetryContext.CONTEXT_KEY, telemetryContext);
    }

    /**
     * Runs one callback with gRPC context and MDC binding, restoring both even if it throws.
     *
     * @param callback callback to invoke
     */
    public void run(final Runnable callback) {
        Objects.requireNonNull(callback, "callback must not be null");
        final Context previous = grpcContext.attach();
        try (MdcScope ignored = new MdcScope(telemetryContext)) {
            callback.run();
        } finally {
            grpcContext.detach(previous);
        }
    }
}