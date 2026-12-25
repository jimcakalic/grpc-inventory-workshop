package com.workshop.transport.client;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.workshop.transport.security.GrpcTlsContexts;
import io.grpc.ManagedChannel;
import org.junit.jupiter.api.Test;

/** Verifies address and resolver-target channel construction and input validation. */
class NettyGrpcChannelFactoryTest {

    @Test
    void buildsAddressAndResolverTargetChannels() {
        final NettyGrpcChannelFactory factory = new NettyGrpcChannelFactory(new GrpcTlsContexts());
        final ManagedChannel address = factory.openAddress("localhost", 12_345);
        final ManagedChannel target = factory.openTarget("dns:///localhost:12345", "pick_first");
        assertNotNull(address);
        assertNotNull(target);
        address.shutdownNow();
        target.shutdownNow();
    }

    @Test
    void rejectsInvalidChannelTargets() {
        final NettyGrpcChannelFactory factory = new NettyGrpcChannelFactory(new GrpcTlsContexts());
        assertThrows(NullPointerException.class, () -> new NettyGrpcChannelFactory(null));
        assertThrows(IllegalArgumentException.class, () -> factory.openAddress(null, 1));
        assertThrows(IllegalArgumentException.class, () -> factory.openAddress(" ", 1));
        assertThrows(IllegalArgumentException.class, () -> factory.openAddress("localhost", 0));
        assertThrows(IllegalArgumentException.class, () -> factory.openAddress("localhost", 65_536));
        assertThrows(NullPointerException.class, () -> factory.openTarget(null, "pick_first"));
        assertThrows(IllegalArgumentException.class, () -> factory.openTarget(" ", "pick_first"));
        assertThrows(IllegalArgumentException.class, () -> factory.openTarget("dns:///localhost:1", null));
        assertThrows(IllegalArgumentException.class, () -> factory.openTarget("dns:///localhost:1", " "));
    }
}