package com.workshop.inventory.client.multiplex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.workshop.grpc.inventory.proto.StreamFrame;
import org.junit.jupiter.api.Test;

class CorrelatedFrameTest {

    @Test
    void requiresAFrameWithANonblankCorrelationIdentifier() {
        assertThrows(NullPointerException.class, () -> new CorrelatedFrame(null));
        assertThrows(IllegalArgumentException.class, () -> new CorrelatedFrame(StreamFrame.getDefaultInstance()));
        final CorrelatedFrame frame = new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("correlation-1")
                .build());
        assertEquals("correlation-1", frame.correlationId());
    }
}