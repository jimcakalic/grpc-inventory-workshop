package com.workshop.transport.client;

import com.workshop.transport.security.GrpcTlsContexts;
import io.grpc.ManagedChannel;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import java.util.Objects;

/** Builds explicitly configured Netty gRPC channels without owning their shutdown lifecycle. */
public final class NettyGrpcChannelFactory {

    private final GrpcTlsContexts tlsContexts;

    /**
     * Creates a channel builder backed by the selected plaintext or TLS profile.
     *
     * @param tlsContexts profile-selected transport security settings
     */
    public NettyGrpcChannelFactory(final GrpcTlsContexts tlsContexts) {
        this.tlsContexts = Objects.requireNonNull(tlsContexts, "tlsContexts must not be null");
    }

    /**
     * Opens a channel to a concrete host and port.
     *
     * @param host remote host
     * @param port remote port
     * @return configured managed channel
     */
    public ManagedChannel openAddress(final String host, final int port) {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("host must not be blank");
        }
        if (port <= 0 || port > 65_535) {
            throw new IllegalArgumentException("port must be between 1 and 65535");
        }
        return tlsContexts.configureClient(NettyChannelBuilder.forAddress(host, port)).build();
    }

    /**
     * Opens a channel to a resolver-backed target and applies its load-balancing policy.
     *
     * @param target logical service target
     * @param balancingPolicy gRPC policy registered in the process
     * @return configured managed channel
     */
    public ManagedChannel openTarget(final String target, final String balancingPolicy) {
        Objects.requireNonNull(target, "target must not be null");
        if (target.isBlank()) {
            throw new IllegalArgumentException("target must not be blank");
        }
        if (balancingPolicy == null || balancingPolicy.isBlank()) {
            throw new IllegalArgumentException("balancingPolicy must not be blank");
        }
        return tlsContexts.configureClient(NettyChannelBuilder.forTarget(target))
                .defaultLoadBalancingPolicy(balancingPolicy)
                .build();
    }
}