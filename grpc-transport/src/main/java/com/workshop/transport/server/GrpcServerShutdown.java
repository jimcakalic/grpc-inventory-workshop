package com.workshop.transport.server;

import io.grpc.Server;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Coordinates bounded gRPC server termination before closing its application-owned RPC executor. */
@SuppressWarnings({"PMD.DoNotUseThreads", "PMD.CommentDefaultAccessModifier"})
public final class GrpcServerShutdown {

    private static final Logger LOG = LoggerFactory.getLogger(GrpcServerShutdown.class);

    private final Server server;
    private final ExecutorService executor;
    private final long waitMillis;

    /**
     * Creates the ordered shutdown operation for one server and its request executor.
     *
     * @param server gRPC transport server to drain
     * @param executor application-owned request executor
     * @param waitMillis timeout for each graceful or forced termination wait
     */
    public GrpcServerShutdown(final Server server, final ExecutorService executor, final long waitMillis) {
        this.server = Objects.requireNonNull(server, "server must not be null");
        this.executor = Objects.requireNonNull(executor, "executor must not be null");
        if (waitMillis <= 0) {
            throw new IllegalArgumentException("waitMillis must be positive");
        }
        this.waitMillis = waitMillis;
    }

    /**
     * Drains the server before shutting down the executor and records whether interruption occurred.
     *
     * @return true when the calling thread was interrupted during shutdown
     */
    public boolean stop() {
        boolean interrupted = Thread.interrupted();
        server.shutdown();
        if (interrupted) {
            server.shutdownNow();
            interrupted |= awaitForcedServerTermination();
        } else {
            try {
                if (!server.awaitTermination(waitMillis, TimeUnit.MILLISECONDS)) {
                    server.shutdownNow();
                    interrupted |= awaitForcedServerTermination();
                }
            } catch (InterruptedException exception) {
                interrupted = true;
                server.shutdownNow();
                interrupted |= awaitForcedServerTermination();
            }
        }
        if (server.isTerminated()) {
            interrupted |= stopExecutor();
        } else {
            LOG.error("gRPC server did not terminate; application executor remains available for callbacks");
        }
        return interrupted;
    }

    private boolean awaitForcedServerTermination() {
        boolean interrupted = false;
        try {
            if (!server.awaitTermination(waitMillis, TimeUnit.MILLISECONDS)) {
                LOG.error("gRPC server did not terminate after forced shutdown");
            }
        } catch (InterruptedException exception) {
            interrupted = true;
            server.shutdownNow();
            try {
                if (!server.awaitTermination(waitMillis, TimeUnit.MILLISECONDS)) {
                    LOG.error("gRPC server did not terminate after forced shutdown");
                }
            } catch (InterruptedException retryException) {
                interrupted = true;
                LOG.error("Interrupted while awaiting forced gRPC server termination");
            }
        }
        return interrupted;
    }

    private boolean stopExecutor() {
        boolean interrupted = false;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(waitMillis, TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
                if (!executor.awaitTermination(waitMillis, TimeUnit.MILLISECONDS)) {
                    LOG.warn("gRPC request executor did not terminate after forced shutdown");
                }
            }
        } catch (InterruptedException exception) {
            interrupted = true;
            executor.shutdownNow();
            try {
                if (!executor.awaitTermination(waitMillis, TimeUnit.MILLISECONDS)) {
                    LOG.warn("gRPC request executor did not terminate after forced shutdown");
                }
            } catch (InterruptedException retryException) {
                interrupted = true;
                LOG.warn("Interrupted while awaiting gRPC request executor termination");
            }
        }
        return interrupted;
    }
}