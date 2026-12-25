package com.workshop.transport.server;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Closes request admission atomically and waits for admitted operations to leave their critical work.
 *
 * <p>The lock protects admission and the active count; operation execution occurs outside the lock. This collaborator
 * is safe to share across gRPC request threads and is intended to be closed during server shutdown.</p>
 */
public final class RequestAdmission {

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition drained = lock.newCondition();
    private boolean accepting = true;
    private int activeRequests;

    /** Creates an open admission gate for a newly starting server. */
    @SuppressWarnings("PMD.UnnecessaryConstructor")
    public RequestAdmission() {
        super();
    }

    /**
     * Executes an operation only if it was admitted before draining began.
     *
     * @param operation request operation
     * @param <T> operation result type
     * @return operation result
     * @throws RequestDrainingException when admission is closed
     */
    public <T> T execute(final Supplier<T> operation) {
        Objects.requireNonNull(operation, "operation must not be null");
        lock.lock();
        try {
            if (!accepting) {
                throw new RequestDrainingException();
            }
            activeRequests++;
        } finally {
            lock.unlock();
        }
        try {
            return operation.get();
        } finally {
            completeRequest();
        }
    }

    /** Prevents all subsequent request operations from entering. */
    public void beginDrain() {
        lock.lock();
        try {
            accepting = false;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Waits up to the supplied bound for all previously admitted operations to complete.
     *
     * @param timeout maximum wait duration
     * @return true when all admitted requests completed, false when the bound elapsed or interruption occurred
     */
    @SuppressWarnings("PMD.DoNotUseThreads")
    public boolean awaitDrained(final Duration timeout) {
        Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must not be negative");
        }
        final long timeoutNanos;
        try {
            timeoutNanos = timeout.toNanos();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("timeout must fit in nanoseconds", exception);
        }
        long remainingNanos = timeoutNanos;
        boolean interrupted = false;
        lock.lock();
        try {
            while (activeRequests > 0 && remainingNanos > 0) {
                try {
                    remainingNanos = drained.awaitNanos(remainingNanos);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    interrupted = true;
                    remainingNanos = 0;
                }
            }
            return !interrupted && activeRequests == 0;
        } finally {
            lock.unlock();
        }
    }

    private void completeRequest() {
        lock.lock();
        try {
            activeRequests--;
            if (activeRequests == 0) {
                drained.signalAll();
            }
        } finally {
            lock.unlock();
        }
    }
}