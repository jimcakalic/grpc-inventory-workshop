package com.workshop.inventory.client;

import com.workshop.transport.client.NettyGrpcChannelFactory;
import com.workshop.transport.security.GrpcTlsContexts;
import io.grpc.ManagedChannel;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Builds the inventory channel using the explicit shard-aware gRPC load-balancing policy.
 */
@Component
public final class NettyInventoryChannelFactory implements InventoryChannelFactory {

    private final String balancingPolicy;
    private final NettyGrpcChannelFactory channelFactory;

    /**
     * Captures the workshop balancing policy used by every client channel.
     */
    public NettyInventoryChannelFactory(final GrpcTlsContexts tlsContexts) {
        super();
        this.balancingPolicy = "workshop_shard_lb";
        this.channelFactory = new NettyGrpcChannelFactory(Objects.requireNonNull(tlsContexts, "tlsContexts must not be null"));
    }

    /**
     * Creates the Netty inventory transport for the validated logical service target.
     *
     * @param target registry-backed inventory target URI
     * @return managed channel using the active profile's transport security
     */
    @Override
    public ManagedChannel open(final String target) {
        Objects.requireNonNull(target, "target must not be null");
        return channelFactory.openTarget(target, balancingPolicy);
    }
}