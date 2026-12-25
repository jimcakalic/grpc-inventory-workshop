package com.workshop.transport.client;

/**
 * Exposes a transport-independent correlation key for one request or response frame.
 */
public interface CorrelatedMessage {

    /**
     * Returns the non-blank key used to match outbound requests with inbound responses.
     *
     * @return request/response correlation key
     */
    String correlationId();
}