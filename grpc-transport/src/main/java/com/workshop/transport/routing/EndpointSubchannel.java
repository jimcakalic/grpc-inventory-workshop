package com.workshop.transport.routing;

import io.grpc.ConnectivityState;
import io.grpc.LoadBalancer;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Owns one gRPC subchannel's connectivity state, reconnect request, and close operation.
 *
 * <p>gRPC may invoke the state listener from its transport executor while callers inspect the current state from a
 * load-balancer callback. Connectivity is atomically published for visibility across those threads; the wrapped
 * subchannel remains owned by the parent load balancer and is not closed automatically.</p>
 */
public final class EndpointSubchannel {

    private final LoadBalancer.Subchannel delegate;
    private final AtomicReference<ConnectivityState> connectivity;

    /**
     * Wraps a gRPC subchannel before it is started.
     *
     * @param delegate gRPC-managed transport subchannel
     */
    public EndpointSubchannel(final LoadBalancer.Subchannel delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
        this.connectivity = new AtomicReference<>(ConnectivityState.IDLE);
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
            final ConnectivityState currentState = stateInfo.getState();
            connectivity.set(currentState);
            if (currentState == ConnectivityState.IDLE) {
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
        return connectivity.get() == ConnectivityState.READY;
    }

    /**
     * Indicates whether the channel should wait for this endpoint to connect.
     *
     * @return true while connecting or idle
     */
    public boolean awaitsConnection() {
        final ConnectivityState currentState = connectivity.get();
        return currentState == ConnectivityState.CONNECTING || currentState == ConnectivityState.IDLE;
    }

    /**
     * Returns the underlying subchannel for a selected call.
     *
     * @return gRPC-managed subchannel
     */
    public LoadBalancer.Subchannel selectForCall() {
        return delegate;
    }

    /** Closes this endpoint transport. */
    public void close() {
        delegate.shutdown();
    }
}