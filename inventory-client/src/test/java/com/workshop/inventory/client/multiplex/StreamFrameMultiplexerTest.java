package com.workshop.inventory.client.multiplex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.workshop.grpc.inventory.proto.ErrorDetail;
import com.workshop.grpc.inventory.proto.ReserveRequest;
import com.workshop.grpc.inventory.proto.StreamFrame;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.Test;

/**
 * Verifies frame correlation, unmatched inbound handling, and fail-fast stream interruption behavior.
 */
class StreamFrameMultiplexerTest {

    @Test
    void correlatesInboundResponseToPendingRequest() throws Exception {
        final List<CorrelatedFrame> sent = new ArrayList<>();
        final StreamFrameMultiplexer multiplexer = new StreamFrameMultiplexer(sent::add);

        final CorrelatedFrame request = new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("corr-1")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-1")
                        .setQuantity(1)
                        .setIdempotencyKey("retry-1"))
                .build());
        final CompletableFuture<CorrelatedFrame> future = multiplexer.send(request);
        assertEquals(1, sent.size());
        assertThrows(IllegalArgumentException.class, () -> multiplexer.send(request));
        final CorrelatedFrame response = new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("corr-1")
                .setErrorDetail(ErrorDetail.newBuilder().setMessage("reserved"))
                .build());
        assertTrue(multiplexer.completeInbound(response));
        assertEquals("reserved", future.get().frame().getErrorDetail().getMessage());
        assertFalse(multiplexer.completeInbound(response));
    }

    @Test
    void failsPendingRequestsOnStreamInterruption() {
        final StreamFrameMultiplexer multiplexer = new StreamFrameMultiplexer(frame -> {});
        final CompletableFuture<CorrelatedFrame> future = multiplexer.send(new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("corr-2")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-2")
                        .setQuantity(1)
                        .setIdempotencyKey("retry-2"))
                .build()));

        multiplexer.failAllInFlight(new IllegalStateException("stream interruption"));

        final ExecutionException ex = assertThrows(ExecutionException.class, future::get);
        assertEquals("stream interruption", ex.getCause().getMessage());
    }

    @Test
    void completesFutureExceptionallyWhenOutboundWriterRejectsFrame() {
        final StreamFrameMultiplexer multiplexer = new StreamFrameMultiplexer(frame -> {
            throw new IllegalStateException("outbound stream unavailable");
        });
        final CompletableFuture<CorrelatedFrame> future = multiplexer.send(new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId("corr-3")
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku("SKU-3")
                        .setQuantity(1)
                        .setIdempotencyKey("retry-3"))
                .build()));

        assertThrows(ExecutionException.class, future::get);
    }

    @Test
    void failsOnlyRequestsOwnedByAnInterruptedShardSession() {
        final StreamFrameMultiplexer multiplexer = new StreamFrameMultiplexer(frame -> {});
        final CorrelatedFrame firstRequest = request("first", "SKU-A");
        final CorrelatedFrame secondRequest = request("second", "SKU-B");
        final CompletableFuture<CorrelatedFrame> firstFuture = multiplexer.send(firstRequest);
        final CompletableFuture<CorrelatedFrame> secondFuture = multiplexer.send(secondRequest);

        multiplexer.failMatchingInFlight(
                frame -> "SKU-A".equals(frame.frame().getReserveRequest().getSku()),
                new IllegalStateException("shard interrupted"));

        assertThrows(ExecutionException.class, firstFuture::get);
        assertFalse(secondFuture.isDone());
        assertTrue(multiplexer.completeInbound(response("second")));
        assertEquals("second", secondFuture.join().correlationId());
    }

    @Test
    void preservesAResponseThatArrivesWhileShardFailureIsSelected() {
        final StreamFrameMultiplexer multiplexer = new StreamFrameMultiplexer(frame -> {});
        final CorrelatedFrame request = request("racing-response", "SKU-RACE");
        final CompletableFuture<CorrelatedFrame> future = multiplexer.send(request);
        final CorrelatedFrame response = response("racing-response");

        multiplexer.failMatchingInFlight(pending -> {
            assertTrue(multiplexer.completeInbound(response));
            return true;
        }, new IllegalStateException("session interrupted"));

        assertEquals("completed", future.join().frame().getErrorDetail().getMessage());
    }

    private static CorrelatedFrame request(final String correlationId, final String sku) {
        return new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId(correlationId)
                .setReserveRequest(ReserveRequest.newBuilder()
                        .setSku(sku)
                        .setQuantity(1)
                        .setIdempotencyKey("retry-" + correlationId))
                .build());
    }

    private static CorrelatedFrame response(final String correlationId) {
        return new CorrelatedFrame(StreamFrame.newBuilder()
                .setCorrelationId(correlationId)
                .setErrorDetail(ErrorDetail.newBuilder().setMessage("completed"))
                .build());
    }
}
