package com.workshop.inventory.client;

import com.workshop.transport.client.NettyGrpcChannelFactory;
import com.workshop.transport.security.GrpcTlsContexts;
import com.workshop.transport.telemetry.GrpcClientTelemetryInterceptor;
import io.grpc.ManagedChannel;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Builds the inventory channel using the explicit shard-aware gRPC load-balancing policy.
 */
@Component
public final class NettyInventoryChannelFactory implements InventoryChannelFactory {

    private final String balancingPolicy;
    private final NettyGrpcChannelFactory channelFactory;

    /** Creates the plaintext test variant for package-local channel lifecycle tests. */
    @SuppressWarnings("PMD.CommentDefaultAccessModifier")
    NettyInventoryChannelFactory(final GrpcTlsContexts tlsContexts) {
        super();
        this.balancingPolicy = "workshop_shard_lb";
        this.channelFactory = new NettyGrpcChannelFactory(Objects.requireNonNull(tlsContexts, "tlsContexts must not be null"));
    }

    /**
     * Captures the workshop balancing policy used by every client channel.
     *
     * @param tlsContexts profile-selected transport security settings
     * @param telemetry shared client metadata and SLI interceptor
     */
    @Autowired
    public NettyInventoryChannelFactory(
            final GrpcTlsContexts tlsContexts, final GrpcClientTelemetryInterceptor telemetry) {
        super();
        this.balancingPolicy = "workshop_shard_lb";
        this.channelFactory = new NettyGrpcChannelFactory(
                Objects.requireNonNull(tlsContexts, "tlsContexts must not be null"),
                List.of(Objects.requireNonNull(telemetry, "telemetry must not be null")));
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