/**
 * Domain-independent gRPC correlation propagation, callback-scoped logging context, and transport SLI measurement.
 * Interceptors are thread-safe and keep unbounded external identifiers out of metric tags.
 */
package com.workshop.transport.telemetry;