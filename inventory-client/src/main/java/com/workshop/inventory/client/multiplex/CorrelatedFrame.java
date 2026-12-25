package com.workshop.inventory.client.multiplex;

import com.workshop.grpc.inventory.proto.StreamFrame;
import com.workshop.transport.client.CorrelatedMessage;
import java.util.Objects;

/**
 * Immutable frame memento carrying a correlation identifier across a bidirectional gRPC stream.
 *
 * @param frame protobuf request or response frame carrying its correlation identifier
 */
public record CorrelatedFrame(StreamFrame frame) implements CorrelatedMessage {

    /** Validates frame invariants. */
    public CorrelatedFrame {
        Objects.requireNonNull(frame, "frame must not be null");
        if (frame.getCorrelationId().isBlank()) {
            throw new IllegalArgumentException("frame correlationId must not be blank");
        }
    }

    /**
     * Returns the correlation key carried by the immutable protobuf frame.
     *
     * @return non-blank frame correlation identifier
     */
    @Override
    public String correlationId() {
        return frame.getCorrelationId();
    }
}
