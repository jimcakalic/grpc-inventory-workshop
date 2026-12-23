package com.workshop.grpc.common.routing;

import io.grpc.ConnectivityState;
import io.grpc.LoadBalancer;
import java.util.Objects;

/**
 * Owns one endpoint subchannel's connectivity state and reconnection behavior.
 */
final class EndpointSubchannel {

    private final LoadBalancer.Subchannel delegate;
    private ConnectivityState connectivity;

    /**
     * Wraps a gRPC subchannel before it is started.
     *
     * @param delegate gRPC-managed transport subchannel
     */
    public EndpointSubchannel(final LoadBalancer.Subchannel delegate) {
        super();
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
        this.connectivity = ConnectivityState.IDLE;
    }

    /**
     * Starts the gRPC state callback and requests a connection.
     *
     * @param stateConsumer callback invoked after each observed state transition
     */
    @SuppressWarnings("PMD.LawOfDemeter")
    public void start(final Runnable stateConsumer) {
        Objects.requireNonNull(stateConsumer, "stateConsumer must not be null");
        delegate.start(stateInfo -> {
            connectivity = stateInfo.getState();
            if (connectivity == ConnectivityState.IDLE) {
                delegate.requestConnection();
            }
            stateConsumer.run();
        });
        delegate.requestConnection();
    }

    /**
     * Indicates whether this endpoint can currently receive calls.
     *
     * @return true only while the subchannel is ready
     */
    public boolean canServeCalls() {
        return connectivity == ConnectivityState.READY;
    }

    /**
     * Indicates whether the channel should wait for this endpoint to connect.
     *
     * @return true while connecting or idle
     */
    public boolean awaitsConnection() {
        return connectivity == ConnectivityState.CONNECTING || connectivity == ConnectivityState.IDLE;
    }

    /**
     * Returns the underlying subchannel for a selected call.
     *
     * @return gRPC-managed subchannel
     */
    public LoadBalancer.Subchannel selectForCall() {
        return delegate;
    }

    /**
     * Closes this endpoint transport.
     */
    public void close() {
        delegate.shutdown();
    }
}