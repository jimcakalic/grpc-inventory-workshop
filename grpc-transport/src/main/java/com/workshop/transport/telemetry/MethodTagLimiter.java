package com.workshop.transport.telemetry;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Bounds dynamic RPC method labels before they are registered as persistent Micrometer series.
 */
final class MethodTagLimiter {

    /* default */ static final int DEFAULT_LIMIT = 100;
    private static final int MINIMUM_LIMIT = 1;
    private static final String OVERFLOW = "__overflow__";

    private final Set<String> admittedMethods;
    private final ReentrantLock admissionLock;
    private final int limit;

    /**
     * Creates a thread-safe method-label budget.
     *
     * @param limit maximum distinct method values admitted before aggregation
     */
    /* default */ MethodTagLimiter(final int limit) {
        if (limit < MINIMUM_LIMIT) {
            throw new IllegalArgumentException("limit must be positive");
        }
        this.limit = limit;
        admittedMethods = new HashSet<>();
        admissionLock = new ReentrantLock();
    }

    /**
     * Admits a new method name or maps it to the shared overflow label.
     *
     * @param method gRPC fully qualified method name
     * @return admitted method name or the overflow label
     */
    /* default */ String select(final String method) {
        Objects.requireNonNull(method, "method must not be null");
        admissionLock.lock();
        String selected = OVERFLOW;
        try {
            if (admittedMethods.contains(method)) {
                selected = method;
            } else if (admittedMethods.size() < limit && !OVERFLOW.equals(method)) {
                admittedMethods.add(method);
                selected = method;
            }
        } finally {
            admissionLock.unlock();
        }
        return selected;
    }
}