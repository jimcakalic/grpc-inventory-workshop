package com.workshop.grpc.common.discovery;

import com.workshop.grpc.registry.proto.EndpointSnapshot;
import io.grpc.Attributes;
import io.grpc.EquivalentAddressGroup;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;

/**
 * Maps immutable registry snapshots into gRPC address groups while preserving shard metadata.
 */
public final class EndpointAddressTranslator {

    private final BiFunction<String, Integer, InetSocketAddress> addressFactory;

    /**
     * Creates a translator using the supplied endpoint socket-address factory.
     *
     * @param addressFactory creates socket addresses from the advertised host and port
     */
    public EndpointAddressTranslator(final BiFunction<String, Integer, InetSocketAddress> addressFactory) {
        super();
        this.addressFactory = Objects.requireNonNull(addressFactory, "addressFactory must not be null");
    }

    /**
     * Converts every advertised registry endpoint into a single-address group.
     *
     * @param snapshot registry topology snapshot
     * @return ordered address groups with instance and shard attributes
     */
    public List<EquivalentAddressGroup> translate(final EndpointSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        return snapshot.getEndpointsList().stream()
                .map(endpoint -> new EquivalentAddressGroup(
                        addressFactory.apply(endpoint.getHost(), endpoint.getPort()),
                        Attributes.newBuilder()
                                .set(EndpointAttributes.INSTANCE_ID, endpoint.getInstanceId())
                                .set(EndpointAttributes.SHARD_ID, endpoint.getShardId())
                                .set(EndpointAttributes.TOTAL_SHARDS, endpoint.getTotalShards())
                                .build()))
                .toList();
    }
}