package com.workshop.grpc.common.routing;

import com.workshop.grpc.common.discovery.EndpointAttributes;
import io.grpc.LoadBalancer;
import io.grpc.Metadata;
import io.grpc.Status;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Selects ready subchannels by explicit instance, SKU shard affinity, or round-robin fallback.
 */
public final class ShardSubchannelPicker extends LoadBalancer.SubchannelPicker {

    private final List<LoadBalancer.Subchannel> readySubchannels;
    private final AtomicInteger nextIndex;
    private final Status unavailableStatus;

    /**
     * Creates a picker over the currently ready endpoint subchannels.
     *
     * @param readySubchannels immutable or concurrently stable ready subchannel list
     */
    public ShardSubchannelPicker(final List<LoadBalancer.Subchannel> readySubchannels) {
        this(readySubchannels, Status.UNAVAILABLE.withDescription("No ready inventory endpoints"));
    }

    /**
     * Creates a picker retaining a name-resolution failure while no endpoint is ready.
     *
     * @param readySubchannels immutable or concurrently stable ready subchannel list
     * @param unavailableStatus status returned when no endpoint is available
     */
    public ShardSubchannelPicker(
            final List<LoadBalancer.Subchannel> readySubchannels,
            final Status unavailableStatus) {
        super();
        this.readySubchannels = List.copyOf(Objects.requireNonNull(readySubchannels, "readySubchannels must not be null"));
        this.nextIndex = new AtomicInteger();
        this.unavailableStatus = Objects.requireNonNull(unavailableStatus, "unavailableStatus must not be null");
    }

    /**
     * Picks the endpoint requested by routing metadata, or a deterministic fallback endpoint.
     *
     * @param args call headers used for affinity selection
     * @return selected subchannel or an unavailable result if no endpoint can serve the call
     */
    @Override
    @SuppressWarnings("PMD.LawOfDemeter")
    public LoadBalancer.PickResult pickSubchannel(final LoadBalancer.PickSubchannelArgs args) {
        final LoadBalancer.PickResult result;
        if (readySubchannels.isEmpty()) {
            result = LoadBalancer.PickResult.withError(unavailableStatus);
        } else {
            final Metadata headers = args.getHeaders();
            final String targetInstance = headers.get(RoutingHeaders.TARGET_INSTANCE);
            final String targetSku = headers.get(RoutingHeaders.TARGET_SKU);
            if (targetInstance != null) {
                result = findInstance(targetInstance);
            } else if (targetSku != null && !targetSku.isBlank()) {
                result = findShard(targetSku);
            } else {
                final int index = Math.floorMod(nextIndex.getAndIncrement(), readySubchannels.size());
                result = LoadBalancer.PickResult.withSubchannel(readySubchannels.get(index));
            }
        }
        return result;
    }

    private LoadBalancer.PickResult findInstance(final String instanceId) {
        return readySubchannels.stream()
                .filter(subchannel -> instanceId.equals(subchannel.getAttributes().get(EndpointAttributes.INSTANCE_ID)))
                .findFirst()
                .map(LoadBalancer.PickResult::withSubchannel)
                .orElseGet(() -> LoadBalancer.PickResult.withError(
                        Status.UNAVAILABLE.withDescription("Target inventory instance is not ready: " + instanceId)));
    }

    private LoadBalancer.PickResult findShard(final String sku) {
        final Integer totalShards = readySubchannels.stream()
                .map(subchannel -> subchannel.getAttributes().get(EndpointAttributes.TOTAL_SHARDS))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
        final LoadBalancer.PickResult result;
        if (totalShards == null || totalShards <= 0) {
            result = LoadBalancer.PickResult.withError(
                    Status.UNAVAILABLE.withDescription("Inventory shard topology is invalid"));
        } else {
            final int shardId = Math.floorMod(sku.hashCode(), totalShards);
            result = readySubchannels.stream()
                    .filter(subchannel -> Objects.equals(
                            shardId,
                            subchannel.getAttributes().get(EndpointAttributes.SHARD_ID)))
                    .findFirst()
                    .map(LoadBalancer.PickResult::withSubchannel)
                    .orElseGet(() -> LoadBalancer.PickResult.withError(
                            Status.UNAVAILABLE.withDescription("No ready endpoint for inventory shard " + shardId)));
        }
        return result;
    }
}