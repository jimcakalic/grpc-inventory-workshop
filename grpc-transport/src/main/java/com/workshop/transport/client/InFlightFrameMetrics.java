package com.workshop.transport.client;

import com.workshop.transport.telemetry.GrpcTransportMetrics;
import io.micrometer.core.instrument.Counter;

/**
 * Owns optional legacy timeout-counter or shared active-frame/deadline accounting for a multiplexer.
 */
final class InFlightFrameMetrics {

    private final Counter timeoutCounter;
    private final GrpcTransportMetrics transportMetrics;

    /**
     * Package-local collaborator that selects one frame metric recorder.
     *
     * @param timeoutCounter legacy timeout counter, null when shared metrics are used
     * @param transportMetrics shared recorder, null when a legacy counter is used
     */
    public InFlightFrameMetrics(final Counter timeoutCounter, final GrpcTransportMetrics transportMetrics) {
        if ((timeoutCounter == null) == (transportMetrics == null)) {
            throw new IllegalArgumentException("exactly one frame metrics recorder is required");
        }
        this.timeoutCounter = timeoutCounter;
        this.transportMetrics = transportMetrics;
    }

    /** Records the admission of one pending frame. */
    public void frameStarted() {
        if (transportMetrics != null) {
            transportMetrics.frameStarted();
        }
    }

    /** Records removal of one pending frame. */
    public void frameFinished() {
        if (transportMetrics != null) {
            transportMetrics.frameFinished();
        }
    }

    /** Records one timeout using the configured metrics boundary. */
    public void frameTimedOut() {
        if (transportMetrics != null) {
            transportMetrics.frameTimedOut();
        } else {
            timeoutCounter.increment();
        }
    }
}