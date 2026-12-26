package com.workshop.transport.telemetry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TraceStateTest {

    @Test
    void acceptsW3cMembersAndOptionalWhitespace() {
        final String value = "vendor=value,\t tenant@system=item with spaces";

        assertEquals(value, TraceState.parse(value).orElseThrow().value());
        assertEquals("vendor=!#-:< >~", TraceState.parse("vendor=!#-:< >~").orElseThrow().value());
        assertEquals("vendor=", TraceState.parse("vendor=").orElseThrow().value());
        assertEquals("", TraceState.parse(null).orElseThrow().value());
        assertEquals("", TraceState.parse("").orElseThrow().value());
        assertThrows(NullPointerException.class, () -> new TraceState(null));
        assertThrows(IllegalArgumentException.class, () -> new TraceState("invalid"));
    }

    @Test
    void rejectsMalformedMembersAndUnboundedLists() {
        final String tooManyMembers = java.util.stream.IntStream.range(0, 33)
                .mapToObj(index -> "k" + index + "=v")
                .collect(java.util.stream.Collectors.joining(","));
        final String tooLongValue = "a=" + "v".repeat(257);

        assertTrue(TraceState.parse("vendor").isEmpty());
        assertTrue(TraceState.parse("=value").isEmpty());
        assertTrue(TraceState.parse("vendor=value,").isEmpty());
        assertTrue(TraceState.parse("vendor=a=b").isEmpty());
        assertTrue(TraceState.parse("Bad=value").isEmpty());
        assertTrue(TraceState.parse("vendor=one,vendor=two").isEmpty());
        assertTrue(TraceState.parse(tooLongValue).isEmpty());
        assertTrue(TraceState.parse("vendor= leading").isEmpty());
        assertTrue(TraceState.parse("vendor=trailing ").isEmpty());
        assertTrue(TraceState.parse(" vendor=value").isEmpty());
        assertTrue(TraceState.parse("vendor=tab\tinside").isEmpty());
        assertTrue(TraceState.parse(tooManyMembers).isEmpty());
        assertTrue(TraceState.parse("x".repeat(513)).isEmpty());
    }
}