package com.workshop.grpc.common.routing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.workshop.grpc.common.discovery.EndpointAttributes;
import io.grpc.Attributes;
import io.grpc.ConnectivityState;
import io.grpc.ConnectivityStateInfo;
import io.grpc.EquivalentAddressGroup;
import io.grpc.LoadBalancer;
import io.grpc.Metadata;
import io.grpc.Status;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ShardAwareLoadBalancerTest {

    @Test
    void providerExposesExpectedPolicyMetadata() {
        final ShardAwareLoadBalancerProvider provider = new ShardAwareLoadBalancerProvider();
        assertTrue(provider.isAvailable());
        assertEquals(5, provider.getPriority());
        assertEquals("workshop_shard_lb", provider.getPolicyName());
        assertNotNull(provider.newLoadBalancer(mock(LoadBalancer.Helper.class)));
        assertThrows(NullPointerException.class, () -> provider.newLoadBalancer(null));
    }

    @Test
    void managesSubchannelsAndRoutesByInstanceShardAndRoundRobin() {
        final LoadBalancer.Helper helper = mock(LoadBalancer.Helper.class);
        final AtomicReference<LoadBalancer.SubchannelStateListener> listener0 = new AtomicReference<>();
        final AtomicReference<LoadBalancer.SubchannelStateListener> listener1 = new AtomicReference<>();

        final LoadBalancer.Subchannel subchannel0 = mockSubchannel("pod-0", 0, 2, listener0);
        final LoadBalancer.Subchannel subchannel1 = mockSubchannel("pod-1", 1, 2, listener1);

        when(helper.createSubchannel(any()))
                .thenReturn(subchannel0)
                .thenReturn(subchannel1);

        final ShardAwareLoadBalancer loadBalancer = new ShardAwareLoadBalancer(helper);

        assertEquals(
                Status.Code.UNAVAILABLE,
                loadBalancer.acceptResolvedAddresses(
                        LoadBalancer.ResolvedAddresses.newBuilder()
                                .setAddresses(List.of())
                                .build()).getCode());

        final EquivalentAddressGroup group0 = addressGroup("10.0.0.1", 9091, "pod-0", 0, 2);
        final EquivalentAddressGroup group1 = addressGroup("10.0.0.2", 9091, "pod-1", 1, 2);

        assertEquals(
                Status.OK,
                loadBalancer.acceptResolvedAddresses(
                        LoadBalancer.ResolvedAddresses.newBuilder()
                                .setAddresses(List.of(group0, group1))
                                .build()));

        listener0.get().onSubchannelState(ConnectivityStateInfo.forNonError(ConnectivityState.CONNECTING));
        verify(helper, atLeastOnce()).updateBalancingState(eq(ConnectivityState.CONNECTING), any());
        listener0.get().onSubchannelState(ConnectivityStateInfo.forNonError(ConnectivityState.READY));
        listener1.get().onSubchannelState(ConnectivityStateInfo.forNonError(ConnectivityState.READY));

        final ArgumentCaptor<LoadBalancer.SubchannelPicker> pickerCaptor =
                ArgumentCaptor.forClass(LoadBalancer.SubchannelPicker.class);
        verify(helper, atLeastOnce()).updateBalancingState(eq(ConnectivityState.READY), pickerCaptor.capture());

        final LoadBalancer.SubchannelPicker activePicker = pickerCaptor.getValue();

        // 1. Explicit instance routing
        final Metadata instanceHeaders = new Metadata();
        instanceHeaders.put(RoutingHeaders.TARGET_INSTANCE, "pod-1");
        assertEquals(subchannel1, activePicker.pickSubchannel(pickArgs(instanceHeaders)).getSubchannel());

        final Metadata missingInstanceHeaders = new Metadata();
        missingInstanceHeaders.put(RoutingHeaders.TARGET_INSTANCE, "pod-99");
        assertEquals(
                Status.Code.UNAVAILABLE,
                activePicker.pickSubchannel(pickArgs(missingInstanceHeaders)).getStatus().getCode());

        // 2. Deterministic SKU shard routing
        final String sku = "SKU-ALPHA";
        final int expectedShard = Math.floorMod(sku.hashCode(), 2);
        final LoadBalancer.Subchannel expectedSubchannel = expectedShard == 0 ? subchannel0 : subchannel1;
        final Metadata skuHeaders = new Metadata();
        skuHeaders.put(RoutingHeaders.TARGET_SKU, sku);
        assertEquals(expectedSubchannel, activePicker.pickSubchannel(pickArgs(skuHeaders)).getSubchannel());

        // 3. Round-robin fallback when no routing headers are set
        final LoadBalancer.Subchannel firstRr = activePicker.pickSubchannel(pickArgs(new Metadata())).getSubchannel();
        final LoadBalancer.Subchannel secondRr = activePicker.pickSubchannel(pickArgs(new Metadata())).getSubchannel();
        assertEquals(subchannel0, firstRr);
        assertEquals(subchannel1, secondRr);

        // 4. Transition to IDLE triggers reconnect; transient failure updates balancing state
        listener0.get().onSubchannelState(ConnectivityStateInfo.forNonError(ConnectivityState.IDLE));
        verify(subchannel0, atLeastOnce()).requestConnection();

        listener0.get().onSubchannelState(ConnectivityStateInfo.forTransientFailure(Status.UNAVAILABLE));
        listener1.get().onSubchannelState(ConnectivityStateInfo.forTransientFailure(Status.UNAVAILABLE));
        verify(helper, atLeastOnce()).updateBalancingState(eq(ConnectivityState.TRANSIENT_FAILURE), any());

        // 5. Removing stale endpoint shuts down removed subchannel
        loadBalancer.acceptResolvedAddresses(
                LoadBalancer.ResolvedAddresses.newBuilder()
                        .setAddresses(List.of(group0))
                        .build());
        verify(subchannel1).shutdown();
        listener1.get().onSubchannelState(ConnectivityStateInfo.forNonError(ConnectivityState.IDLE));

        loadBalancer.shutdown();
        verify(subchannel0).shutdown();
        listener0.get().onSubchannelState(ConnectivityStateInfo.forNonError(ConnectivityState.READY));
        loadBalancer.shutdown();
    }

    @Test
    void emptyPickerReturnsUnavailableError() {
        final ShardSubchannelPicker emptyPicker = new ShardSubchannelPicker(List.of());
        final LoadBalancer.PickResult result = emptyPicker.pickSubchannel(pickArgs(new Metadata()));
        assertNull(result.getSubchannel());
        assertEquals(Status.Code.UNAVAILABLE, result.getStatus().getCode());
    }

    @Test
    void nameResolutionFailureIsReturnedByEmptyPicker() {
        final LoadBalancer.Helper helper = mock(LoadBalancer.Helper.class);
        final ShardAwareLoadBalancer loadBalancer = new ShardAwareLoadBalancer(helper);
        final Status resolutionError = Status.UNAVAILABLE.withDescription("registry unavailable");

        assertThrows(NullPointerException.class, () -> loadBalancer.handleNameResolutionError(null));
        loadBalancer.handleNameResolutionError(resolutionError);

        final ArgumentCaptor<LoadBalancer.SubchannelPicker> pickerCaptor =
                ArgumentCaptor.forClass(LoadBalancer.SubchannelPicker.class);
        verify(helper).updateBalancingState(eq(ConnectivityState.TRANSIENT_FAILURE), pickerCaptor.capture());
        assertEquals(
                "registry unavailable",
                pickerCaptor.getValue().pickSubchannel(pickArgs(new Metadata())).getStatus().getDescription());
        loadBalancer.shutdown();
    }

    @Test
    void closesEndpointsForEmptyTopologyAndRejectsUpdatesAfterShutdown() {
        final LoadBalancer.Helper helper = mock(LoadBalancer.Helper.class);
        final AtomicReference<LoadBalancer.SubchannelStateListener> listener = new AtomicReference<>();
        final LoadBalancer.Subchannel subchannel = mockSubchannel("pod-0", 0, 1, listener);
        when(helper.createSubchannel(any())).thenReturn(subchannel);
        final ShardAwareLoadBalancer loadBalancer = new ShardAwareLoadBalancer(helper);

        assertEquals(Status.OK, loadBalancer.acceptResolvedAddresses(resolved(addressGroup("10.0.0.1", 9091, "pod-0", 0, 1))));
        assertEquals(
                Status.Code.UNAVAILABLE,
                loadBalancer.acceptResolvedAddresses(LoadBalancer.ResolvedAddresses.newBuilder()
                                .setAddresses(List.of())
                                .build())
                        .getCode());
        verify(subchannel).shutdown();

        loadBalancer.shutdown();
        assertEquals(
                Status.Code.UNAVAILABLE,
                loadBalancer.acceptResolvedAddresses(resolved(addressGroup("10.0.0.1", 9091, "pod-0", 0, 1)))
                        .getCode());
        loadBalancer.handleNameResolutionError(Status.UNAVAILABLE);
        verify(helper, times(1)).updateBalancingState(eq(ConnectivityState.TRANSIENT_FAILURE), any());
        verify(helper, times(1)).createSubchannel(any());
    }

    @Test
    void reusesKnownEndpointSubchannels() {
        final LoadBalancer.Helper helper = mock(LoadBalancer.Helper.class);
        final AtomicReference<LoadBalancer.SubchannelStateListener> listener = new AtomicReference<>();
        final LoadBalancer.Subchannel subchannel = mockSubchannel("pod-0", 0, 1, listener);
        when(helper.createSubchannel(any())).thenReturn(subchannel);
        final ShardAwareLoadBalancer loadBalancer = new ShardAwareLoadBalancer(helper);
        final EquivalentAddressGroup group = addressGroup("10.0.0.1", 9091, "pod-0", 0, 1);

        loadBalancer.acceptResolvedAddresses(resolved(group));
        loadBalancer.acceptResolvedAddresses(resolved(group));

        verify(helper, times(1)).createSubchannel(any());
        loadBalancer.shutdown();
    }

    @Test
    void derivesStableIdentityWhenRegistryMetadataIsMissing() {
        final LoadBalancer.Helper helper = mock(LoadBalancer.Helper.class);
        final LoadBalancer.Subchannel subchannel = mock(LoadBalancer.Subchannel.class);
        when(helper.createSubchannel(any())).thenReturn(subchannel);
        final ShardAwareLoadBalancer loadBalancer = new ShardAwareLoadBalancer(helper);
        final EquivalentAddressGroup withoutIdentity = new EquivalentAddressGroup(new InetSocketAddress("10.0.0.9", 9091));
        final EquivalentAddressGroup withBlankIdentity = new EquivalentAddressGroup(
                new InetSocketAddress("10.0.0.10", 9091),
                Attributes.newBuilder().set(EndpointAttributes.INSTANCE_ID, "").build());

        loadBalancer.acceptResolvedAddresses(resolved(withoutIdentity));
        loadBalancer.acceptResolvedAddresses(resolved(withoutIdentity));
        loadBalancer.acceptResolvedAddresses(resolved(withBlankIdentity));

        verify(helper, times(2)).createSubchannel(any());
        loadBalancer.shutdown();
    }

    @Test
    void pickerHandlesMissingAndInvalidShardMetadataAndBlankSku() {
        final LoadBalancer.Subchannel missingMetadata = mock(LoadBalancer.Subchannel.class);
        when(missingMetadata.getAttributes()).thenReturn(Attributes.EMPTY);
        final ShardSubchannelPicker missingTopologyPicker = new ShardSubchannelPicker(List.of(missingMetadata));
        final Metadata skuHeaders = new Metadata();
        skuHeaders.put(RoutingHeaders.TARGET_SKU, "sku");
        assertEquals(
                "Inventory shard topology is invalid",
                missingTopologyPicker.pickSubchannel(pickArgs(skuHeaders)).getStatus().getDescription());

        final LoadBalancer.Subchannel invalidTopology = mockSubchannel("pod-invalid", 0, 0, new AtomicReference<>());
        final ShardSubchannelPicker invalidTopologyPicker = new ShardSubchannelPicker(List.of(invalidTopology));
        assertEquals(
                "Inventory shard topology is invalid",
                invalidTopologyPicker.pickSubchannel(pickArgs(skuHeaders)).getStatus().getDescription());

        final LoadBalancer.Subchannel shardOne = mockSubchannel("pod-1", 1, 2, new AtomicReference<>());
        final ShardSubchannelPicker missingShardPicker = new ShardSubchannelPicker(List.of(shardOne));
        skuHeaders.put(RoutingHeaders.TARGET_SKU, "0");
        assertEquals(
                "No ready endpoint for inventory shard 0",
                missingShardPicker.pickSubchannel(pickArgs(skuHeaders)).getStatus().getDescription());

        final Metadata blankSku = new Metadata();
        blankSku.put(RoutingHeaders.TARGET_SKU, "");
        assertEquals(shardOne, missingShardPicker.pickSubchannel(pickArgs(blankSku)).getSubchannel());
    }

    private static LoadBalancer.ResolvedAddresses resolved(final EquivalentAddressGroup group) {
        return LoadBalancer.ResolvedAddresses.newBuilder()
                .setAddresses(List.of(group))
                .build();
    }

    private static LoadBalancer.Subchannel mockSubchannel(
            final String instanceId,
            final int shardId,
            final int totalShards,
            final AtomicReference<LoadBalancer.SubchannelStateListener> listenerHolder) {
        final LoadBalancer.Subchannel subchannel = mock(LoadBalancer.Subchannel.class);
        final Attributes attributes = Attributes.newBuilder()
                .set(EndpointAttributes.INSTANCE_ID, instanceId)
                .set(EndpointAttributes.SHARD_ID, shardId)
                .set(EndpointAttributes.TOTAL_SHARDS, totalShards)
                .build();
        when(subchannel.getAttributes()).thenReturn(attributes);
        doAnswer(invocation -> {
            listenerHolder.set(invocation.getArgument(0));
            return null;
        }).when(subchannel).start(any());
        return subchannel;
    }

    private static EquivalentAddressGroup addressGroup(
            final String host,
            final int port,
            final String instanceId,
            final int shardId,
            final int totalShards) {
        final Attributes attributes = Attributes.newBuilder()
                .set(EndpointAttributes.INSTANCE_ID, instanceId)
                .set(EndpointAttributes.SHARD_ID, shardId)
                .set(EndpointAttributes.TOTAL_SHARDS, totalShards)
                .build();
        return new EquivalentAddressGroup(new InetSocketAddress(host, port), attributes);
    }

    private static LoadBalancer.PickSubchannelArgs pickArgs(final Metadata headers) {
        final LoadBalancer.PickSubchannelArgs args = mock(LoadBalancer.PickSubchannelArgs.class);
        when(args.getHeaders()).thenReturn(headers);
        return args;
    }
}
