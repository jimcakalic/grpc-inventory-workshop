package com.workshop.grpc.common.discovery;

import com.workshop.grpc.common.retry.JitteredExponentialBackoff;
import io.grpc.ManagedChannel;
import io.grpc.NameResolver;
import io.grpc.NameResolverProvider;
import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Supplies registry-backed resolvers for targets using the {@code inventory} scheme.
 */
@SuppressWarnings("PMD.DoNotUseThreads")
public final class RegistryNameResolverProvider extends NameResolverProvider {

    private final ManagedChannel registryChannel;
    private final ScheduledExecutorService scheduler;
    private final Supplier<JitteredExponentialBackoff> backoffFactory;

    /**
     * Creates the provider with externally managed registry transport resources.
     *
     * @param registryChannel shared registry channel
     * @param scheduler shared reconnect scheduler
     */
    public RegistryNameResolverProvider(
            final ManagedChannel registryChannel,
            final ScheduledExecutorService scheduler) {
        this(registryChannel, scheduler, () -> new JitteredExponentialBackoff(
                Duration.ofSeconds(1),
                Duration.ofSeconds(30),
                0.2,
                8,
                () -> ThreadLocalRandom.current().nextDouble()));
    }

    /**
     * Creates the provider with a factory for independent resolver retry budgets.
     *
     * @param registryChannel shared registry channel
     * @param scheduler shared reconnect scheduler
     * @param backoffFactory creates an isolated strategy for each resolver
     */
    public RegistryNameResolverProvider(
            final ManagedChannel registryChannel,
            final ScheduledExecutorService scheduler,
            final Supplier<JitteredExponentialBackoff> backoffFactory) {
        super();
        this.registryChannel = Objects.requireNonNull(registryChannel, "registryChannel must not be null");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
        this.backoffFactory = Objects.requireNonNull(backoffFactory, "backoffFactory must not be null");
    }

    /**
     * Creates a resolver only for the provider's target scheme.
     *
     * @param target URI supplied by gRPC's channel builder
     * @param args resolver configuration from gRPC
     * @return resolver, or {@code null} for an unrelated scheme
     */
    @Override
    public NameResolver newNameResolver(final URI target, final NameResolver.Args args) {
        return "inventory".equals(target.getScheme())
                ? new RegistryNameResolver(
                        RegistryNameResolver.serviceName(target), registryChannel, scheduler, backoffFactory.get())
                : null;
    }

    /**
     * Returns the default scheme supported by this provider.
     *
     * @return {@code inventory}
     */
    @Override
    public String getDefaultScheme() {
        return "inventory";
    }

    /**
     * Indicates that the provider is ready for gRPC channel construction.
     *
     * @return {@code true}
     */
    @Override
    protected boolean isAvailable() {
        return true;
    }

    /**
     * Returns provider selection priority.
     *
     * @return gRPC provider priority
     */
    @Override
    protected int priority() {
        return 5;
    }
}