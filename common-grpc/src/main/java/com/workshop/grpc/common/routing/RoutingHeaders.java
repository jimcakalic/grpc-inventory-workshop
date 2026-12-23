package com.workshop.grpc.common.routing;

import io.grpc.Metadata;

/**
 * Typed call metadata consumed by the shard-aware load balancer for request affinity.
 */
public final class RoutingHeaders {

    /** Explicit target pod identity. */
    public static final Metadata.Key<String> TARGET_INSTANCE =
            Metadata.Key.of("workshop-target-instance-id", Metadata.ASCII_STRING_MARSHALLER);

    /** SKU whose stable hash determines the target shard. */
    public static final Metadata.Key<String> TARGET_SKU =
            Metadata.Key.of("workshop-target-sku", Metadata.ASCII_STRING_MARSHALLER);

    private RoutingHeaders() {
    }
}