package com.workshop.transport.routing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import io.grpc.ConnectivityState;
import io.grpc.ConnectivityStateInfo;
import io.grpc.LoadBalancer;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Verifies generic subchannel state tracking, reconnection requests, and lifecycle validation. */
class EndpointSubchannelTest {

    @Test
    void followsConnectivityAndReconnectsWhenIdle() {
        final LoadBalancer.Subchannel delegate = mock(LoadBalancer.Subchannel.class);
        final AtomicReference<LoadBalancer.SubchannelStateListener> stateListener = new AtomicReference<>();
        doAnswer(invocation -> {
            stateListener.set(invocation.getArgument(0));
            return null;
        }).when(delegate).start(any());
        final EndpointSubchannel endpoint = new EndpointSubchannel(delegate);
        final AtomicInteger stateChanges = new AtomicInteger();

        assertFalse(endpoint.canServeCalls());
        assertTrue(endpoint.awaitsConnection());
        assertEquals(delegate, endpoint.selectForCall());
        endpoint.start(stateChanges::incrementAndGet);
        verify(delegate).requestConnection();

        stateListener.get().onSubchannelState(ConnectivityStateInfo.forNonError(ConnectivityState.CONNECTING));
        assertFalse(endpoint.canServeCalls());
        assertTrue(endpoint.awaitsConnection());

        stateListener.get().onSubchannelState(ConnectivityStateInfo.forNonError(ConnectivityState.READY));
        assertTrue(endpoint.canServeCalls());
        assertFalse(endpoint.awaitsConnection());

        stateListener.get().onSubchannelState(ConnectivityStateInfo.forNonError(ConnectivityState.IDLE));
        assertFalse(endpoint.canServeCalls());
        assertTrue(endpoint.awaitsConnection());
        verify(delegate, times(2)).requestConnection();

        stateListener.get().onSubchannelState(ConnectivityStateInfo.forTransientFailure(io.grpc.Status.UNAVAILABLE));
        assertFalse(endpoint.canServeCalls());
        assertFalse(endpoint.awaitsConnection());
        assertTrue(stateChanges.get() == 4);
        endpoint.close();
        verify(delegate).shutdown();
    }

    @Test
    void requiresDelegateAndStateConsumer() {
        assertThrows(NullPointerException.class, () -> new EndpointSubchannel(null));
        final EndpointSubchannel endpoint = new EndpointSubchannel(mock(LoadBalancer.Subchannel.class));
        assertThrows(NullPointerException.class, () -> endpoint.start(null));
    }
}