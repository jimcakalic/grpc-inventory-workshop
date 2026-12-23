package com.workshop.grpc.common.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.workshop.grpc.registry.proto.EndpointSnapshot;
import com.workshop.grpc.registry.proto.ServiceEndpoint;
import io.grpc.EquivalentAddressGroup;
import java.net.InetSocketAddress;
import java.util.List;
import org.junit.jupiter.api.Test;

class EndpointAddressTranslatorTest {

    @Test
    void translatesSnapshotEndpointsWithShardAttributes() {
        final EndpointSnapshot snapshot = EndpointSnapshot.newBuilder()
                .setServiceName("warehouse-cluster")
                .setRevision(4L)
                .addEndpoints(ServiceEndpoint.newBuilder()
                        .setInstanceId("inventory-0")
                        .setHost("10.0.0.11")
                        .setPort(9091)
                        .setShardId(0)
                        .setTotalShards(3)
                        .build())
                .build();

        final EndpointAddressTranslator translator = new EndpointAddressTranslator(InetSocketAddress::new);
        final List<EquivalentAddressGroup> result = translator.translate(snapshot);

        assertEquals(1, result.size());
        final EquivalentAddressGroup group = result.get(0);
        assertEquals(new InetSocketAddress("10.0.0.11", 9091), group.getAddresses().get(0));
        assertEquals("inventory-0", group.getAttributes().get(EndpointAttributes.INSTANCE_ID));
        assertEquals(0, group.getAttributes().get(EndpointAttributes.SHARD_ID));
        assertEquals(3, group.getAttributes().get(EndpointAttributes.TOTAL_SHARDS));
    }

    @Test
    void rejectsNullSnapshot() {
        final EndpointAddressTranslator translator = new EndpointAddressTranslator(InetSocketAddress::new);
        assertThrows(NullPointerException.class, () -> translator.translate(null));
    }

    @Test
    void rejectsNullAddressFactory() {
        assertThrows(NullPointerException.class, () -> new EndpointAddressTranslator(null));
    }
}
