package com.workshop.grpc.common.routing;

import com.workshop.grpc.common.discovery.EndpointAttributes;
import com.workshop.transport.routing.EndpointSubchannel;
import io.grpc.Attributes;
import io.grpc.ConnectivityState;
import io.grpc.EquivalentAddressGroup;
import io.grpc.LoadBalancer;
import io.grpc.Status;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Maintains endpoint subchannels and publishes shard-aware picks as gRPC connectivity changes.
 */
public final class ShardAwareLoadBalancer extends LoadBalancer {

    private final Helper helper;
    private final Map<String, EndpointSubchannel> subchannels;
    private boolean stopped;

    /**
     * Creates a balancer using the channel helper for subchannel lifecycle and state publication.
     *
     * @param helper gRPC channel helper
     */
    public ShardAwareLoadBalancer(final Helper helper) {
        super();
        this.helper = Objects.requireNonNull(helper, "helper must not be null");
        this.subchannels = new HashMap<>();
    }

    /**
     * Reconciles endpoint subchannels against the latest registry resolution.
     *
     * @param resolvedAddresses latest resolved topology
     * @return status describing acceptance of the topology
     */
    @Override
    public Status acceptResolvedAddresses(final ResolvedAddresses resolvedAddresses) {
        final Status result;
        if (stopped) {
            result = Status.UNAVAILABLE.withDescription("Load balancer is shut down");
        } else {
            final List<EquivalentAddressGroup> addresses = resolvedAddresses.getAddresses();
            if (addresses.isEmpty()) {
                closeAllSubchannels();
                helper.updateBalancingState(
                        ConnectivityState.TRANSIENT_FAILURE,
                        new ShardSubchannelPicker(List.of()));
                result = Status.UNAVAILABLE.withDescription("Registry returned no inventory endpoints");
            } else {
                final Set<String> endpointIds = new HashSet<>();
                for (final EquivalentAddressGroup address : addresses) {
                    final String endpointId = instanceId(address);
                    endpointIds.add(endpointId);
                    addSubchannelIfMissing(endpointId, address);
                }
                removeStaleSubchannels(endpointIds);
                publishState();
                result = Status.OK;
            }
        }
        return result;
    }

    /**
     * Publishes a transient failure when registry resolution cannot provide endpoints.
     *
     * @param error gRPC name-resolution failure
     */
    @Override
    public void handleNameResolutionError(final Status error) {
        if (!stopped) {
            helper.updateBalancingState(
                    ConnectivityState.TRANSIENT_FAILURE,
                    new ShardSubchannelPicker(List.of(), Objects.requireNonNull(error, "error must not be null")));
        }
    }

    /**
     * Shuts down all endpoint subchannels and rejects subsequent topology updates.
     */
    @Override
    public void shutdown() {
        if (!stopped) {
            stopped = true;
            closeAllSubchannels();
        }
    }

    private void addSubchannelIfMissing(final String endpointId, final EquivalentAddressGroup address) {
        if (!subchannels.containsKey(endpointId)) {
            final Subchannel subchannel = helper.createSubchannel(CreateSubchannelArgs.newBuilder()
                .setAddresses(List.of(address))
                .setAttributes(address.getAttributes())
                .build());
            final EndpointSubchannel entry = new EndpointSubchannel(subchannel);
            subchannels.put(endpointId, entry);
            entry.start(() -> updateSubchannelState(endpointId, entry));
        }
    }

    private void updateSubchannelState(
            final String endpointId,
            final EndpointSubchannel entry) {
        if (!stopped && entry.equals(subchannels.get(endpointId))) {
            publishState();
        }
    }

    private void publishState() {
        final List<Subchannel> ready = new ArrayList<>();
        boolean connecting = false;
        for (final EndpointSubchannel entry : subchannels.values()) {
            if (entry.canServeCalls()) {
                ready.add(entry.selectForCall());
            } else if (entry.awaitsConnection()) {
                connecting = true;
            }
        }
        ConnectivityState publishedState = ConnectivityState.TRANSIENT_FAILURE;
        if (!ready.isEmpty()) {
            publishedState = ConnectivityState.READY;
        }
        if (ready.isEmpty() && connecting) {
            publishedState = ConnectivityState.CONNECTING;
        }
        helper.updateBalancingState(publishedState, new ShardSubchannelPicker(ready));
    }

    private void removeStaleSubchannels(final Set<String> endpointIds) {
        final List<String> staleIds = subchannels.keySet().stream()
                .filter(endpointId -> !endpointIds.contains(endpointId))
                .toList();
        staleIds.forEach(endpointId -> subchannels.remove(endpointId).close());
    }

    private void closeAllSubchannels() {
        subchannels.values().forEach(EndpointSubchannel::close);
        subchannels.clear();
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    private static String instanceId(final EquivalentAddressGroup address) {
        final Attributes attributes = address.getAttributes();
        final String endpointId = attributes.get(EndpointAttributes.INSTANCE_ID);
        final String fallbackId = address.getAddresses().toString();
        final String result;
        if (endpointId == null || endpointId.isBlank()) {
            result = fallbackId;
        } else {
            result = endpointId;
        }
        return result;
    }
}