package com.workshop.inventory.client;

import com.workshop.grpc.common.discovery.RegistryNameResolverProvider;
import com.workshop.grpc.common.routing.ShardAwareLoadBalancerProvider;
import com.workshop.grpc.common.retry.JitteredExponentialBackoff;
import io.grpc.LoadBalancerRegistry;
import io.grpc.ManagedChannel;
import io.grpc.NameResolverRegistry;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Supplier;

/**
 * Owns registration and deregistration of the workshop's explicit gRPC resolver and balancer providers.
 */
@SuppressWarnings("PMD.DoNotUseThreads")
public final class InventoryGrpcProviderRegistration {

    private final RegistryNameResolverProvider resolverProvider;
    private final ShardAwareLoadBalancerProvider balancerProvider;
    private final NameResolverRegistry resolverRegistry;
    private final LoadBalancerRegistry balancerRegistry;
    private boolean resolverActive;
    private boolean balancerActive;

    /**
     * Creates provider instances bound to the registry channel and reconnect scheduler.
     *
     * @param registryChannel shared registry channel
     * @param scheduler resolver reconnect scheduler
     * @param backoffFactory produces isolated reconnect state for each resolver
     */
    public InventoryGrpcProviderRegistration(
            final ManagedChannel registryChannel,
            final ScheduledExecutorService scheduler,
            final ReconnectBackoffFactory backoffFactory) {
        Objects.requireNonNull(registryChannel, "registryChannel must not be null");
        Objects.requireNonNull(scheduler, "scheduler must not be null");
        Objects.requireNonNull(backoffFactory, "backoffFactory must not be null");
        final Supplier<JitteredExponentialBackoff> supplier = backoffFactory::create;
        this.resolverProvider = new RegistryNameResolverProvider(registryChannel, scheduler, supplier);
        this.balancerProvider = new ShardAwareLoadBalancerProvider();
        this.resolverRegistry = NameResolverRegistry.getDefaultRegistry();
        this.balancerRegistry = LoadBalancerRegistry.getDefaultRegistry();
    }

    /**
     * Registers the resolver and load-balancer providers once before channel construction.
     */
    public void register() {
        if (!resolverActive) {
            resolverRegistry.register(resolverProvider);
            resolverActive = true;
        }
        if (!balancerActive) {
            balancerRegistry.register(balancerProvider);
            balancerActive = true;
        }
    }

    /**
     * Removes both providers after the inventory channel has shut down.
     */
    public void deregister() {
        if (balancerActive) {
            balancerRegistry.deregister(balancerProvider);
            balancerActive = false;
        }
        if (resolverActive) {
            resolverRegistry.deregister(resolverProvider);
            resolverActive = false;
        }
    }
}