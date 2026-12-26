package com.workshop.transport.telemetry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TraceParentTest {

    @Test
    void acceptsValidVersionZeroAndRejectsMalformedOrZeroIdentifiers() {
        final String valid = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        final String futureVersion = "01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01-vendor-ext";

        assertEquals(valid, TraceParent.parse(valid).orElseThrow().value());
        assertEquals(futureVersion, TraceParent.parse(futureVersion).orElseThrow().value());
        assertTrue(TraceParent.parse("01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01").isPresent());
        assertTrue(TraceParent.parse(null).isEmpty());
        assertTrue(TraceParent.parse("not-a-traceparent").isEmpty());
        assertTrue(TraceParent.parse("ff-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01").isEmpty());
        assertTrue(TraceParent.parse(valid + "-unexpected").isEmpty());
        assertTrue(TraceParent.parse("01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01- ").isEmpty());
        assertTrue(TraceParent.parse("00-00000000000000000000000000000000-00f067aa0ba902b7-01").isEmpty());
        assertTrue(TraceParent.parse("00-4bf92f3577b34da6a3ce929d0e0e4736-0000000000000000-01").isEmpty());
        assertTrue(TraceParent.parse("00-4BF92F3577B34DA6A3CE929D0E0E4736-00f067aa0ba902b7-01").isEmpty());
        assertThrows(NullPointerException.class, () -> new TraceParent(null));
        assertThrows(IllegalArgumentException.class, () -> new TraceParent("invalid"));
    }
}