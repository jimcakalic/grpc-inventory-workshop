package com.workshop.inventory.client;

import io.grpc.ManagedChannel;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Builds the inventory channel using the explicit shard-aware gRPC load-balancing policy.
 */
@Component
public final class NettyInventoryChannelFactory implements InventoryChannelFactory {

    private final String balancingPolicy;

    /**
     * Captures the workshop balancing policy used by every client channel.
     */
    public NettyInventoryChannelFactory() {
        super();
        this.balancingPolicy = "workshop_shard_lb";
    }

    /**
     * Creates the Netty inventory transport for the validated logical service target.
     *
     * @param target registry-backed inventory target URI
     * @return managed plaintext channel
     */
    @Override
    public ManagedChannel open(final String target) {
        Objects.requireNonNull(target, "target must not be null");
        return NettyChannelBuilder.forTarget(target)
                .usePlaintext()
                .defaultLoadBalancingPolicy(balancingPolicy)
                .build();
    }
}