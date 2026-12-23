package com.workshop.grpc.common.routing;

import io.grpc.LoadBalancer;
import io.grpc.LoadBalancerProvider;
import java.util.Objects;

/**
 * Registers the workshop shard-aware policy with explicit gRPC channel configuration.
 */
public final class ShardAwareLoadBalancerProvider extends LoadBalancerProvider {

    private final String policyName;

    /**
     * Creates the provider and captures its registered policy name.
     */
    public ShardAwareLoadBalancerProvider() {
        super();
        this.policyName = "workshop_shard_lb";
    }

    /**
     * Indicates that this policy is available for channel construction.
     *
     * @return {@code true}
     */
    @Override
    public boolean isAvailable() {
        return true;
    }

    /**
     * Returns the policy selection priority.
     *
     * @return gRPC provider priority
     */
    @Override
    public int getPriority() {
        return 5;
    }

    /**
     * Returns the policy name used in service configuration.
     *
     * @return {@code workshop_shard_lb}
     */
    @Override
    public String getPolicyName() {
        return policyName;
    }

    /**
     * Creates a new balancer bound to the channel helper.
     *
     * @param helper gRPC channel helper
     * @return stateful shard-aware balancer
     */
    @Override
    public LoadBalancer newLoadBalancer(final LoadBalancer.Helper helper) {
        return new ShardAwareLoadBalancer(Objects.requireNonNull(helper, "helper must not be null"));
    }
}