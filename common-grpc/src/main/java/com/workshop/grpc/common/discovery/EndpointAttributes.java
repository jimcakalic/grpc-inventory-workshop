package com.workshop.grpc.common.discovery;

import io.grpc.Attributes;

/**
 * Strongly typed attributes carried from registry snapshots into resolved endpoint groups.
 */
public final class EndpointAttributes {

    /** Registry-assigned pod identity used for explicit instance routing. */
    public static final Attributes.Key<String> INSTANCE_ID = Attributes.Key.create("workshop.instance_id");

    /** Zero-based shard number advertised by the inventory endpoint. */
    public static final Attributes.Key<Integer> SHARD_ID = Attributes.Key.create("workshop.shard_id");

    /** Number of shards in the inventory service topology. */
    public static final Attributes.Key<Integer> TOTAL_SHARDS = Attributes.Key.create("workshop.total_shards");

    private EndpointAttributes() {
    }
}