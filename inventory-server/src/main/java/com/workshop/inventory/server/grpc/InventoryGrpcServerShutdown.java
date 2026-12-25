package com.workshop.inventory.server.grpc;

import com.workshop.transport.server.GrpcServerShutdown;
import io.grpc.Server;
import java.util.concurrent.ExecutorService;

/**
 * Coordinates bounded gRPC server termination before closing its application-owned RPC executor.
 */
@SuppressWarnings({"PMD.CommentDefaultAccessModifier", "PMD.DoNotUseThreads"})
final class InventoryGrpcServerShutdown {

    private final GrpcServerShutdown delegate;

    /**
     * Creates the ordered shutdown operation for one server and its request executor.
     *
     * @param server gRPC transport server to drain
     * @param executor application-owned request executor
     * @param waitMillis timeout for each graceful or forced termination wait
     */
    InventoryGrpcServerShutdown(final Server server, final ExecutorService executor, final long waitMillis) {
        this.delegate = new GrpcServerShutdown(server, executor, waitMillis);
    }

    /**
     * Drains the server before shutting down the executor and records whether interruption occurred.
     *
     * @return true when the calling thread was interrupted during shutdown
     */
    boolean stop() {
        return delegate.stop();
    }
}