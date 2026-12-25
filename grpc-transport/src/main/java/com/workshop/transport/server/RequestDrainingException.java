package com.workshop.transport.server;

/** Indicates that an operation was rejected after transport admission closed for application termination. */
public final class RequestDrainingException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    /** Creates the standard fail-fast draining rejection. */
    public RequestDrainingException() {
        super("Transport is draining and no longer accepts requests");
    }
}