package com.workshop.transport.telemetry;

import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Immutable, bounded W3C trace state retained only alongside a validated trace parent.
 */
public record TraceState(String value) {

    private static final int MAX_HEADER_LENGTH = 512;
    private static final int MAX_MEMBER_COUNT = 32;
    private static final int MAX_VALUE_LENGTH = 256;
    private static final int NO_SEPARATOR = 0;
    private static final Pattern KEY = Pattern.compile(
            "(?:[a-z][a-z0-9_*/-]{0,255}|[a-z][a-z0-9_*/-]{0,240}@[a-z][a-z0-9_*/-]{0,13})");

    /**
     * Validates a trace state value before it enters gRPC context or MDC-adjacent processing.
     *
     * @param value W3C tracestate list, or an empty string when absent
     */
    public TraceState {
        Objects.requireNonNull(value, "value must not be null");
        if (!value.isEmpty() && !isValid(value)) {
            throw new IllegalArgumentException("tracestate must be a valid bounded W3C list");
        }
    }

    /**
     * Parses untrusted trace state without rejecting an RPC for malformed external metadata.
     *
     * @param value untrusted header value
     * @return the validated list, including an empty list for an absent value
     */
    public static Optional<TraceState> parse(final String value) {
        final Optional<TraceState> parsed;
        if (value == null || value.isEmpty()) {
            parsed = Optional.of(empty());
        } else if (isValid(value)) {
            parsed = Optional.of(new TraceState(value));
        } else {
            parsed = Optional.empty();
        }
        return parsed;
    }

    /**
     * Creates the canonical empty value used when no valid vendor state is propagated.
     *
     * @return empty trace state
     */
    public static TraceState empty() {
        return new TraceState("");
    }

    private static boolean isValid(final String value) {
        boolean valid = value.length() <= MAX_HEADER_LENGTH;
        final String[] members = value.split(",", -1);
        valid = valid && members.length <= MAX_MEMBER_COUNT;
        final Set<String> keys = new HashSet<>();
        for (int index = 0; index < members.length; index++) {
            if (valid) {
                final String trimmed = trimOptionalWhitespace(members[index], index > 0, index < members.length - 1);
                final int separator = trimmed.indexOf('=');
                valid = separator > NO_SEPARATOR && separator == trimmed.lastIndexOf('=');
                if (valid) {
                    final String key = trimmed.substring(0, separator);
                    final String memberValue = trimmed.substring(separator + 1);
                    valid = KEY.matcher(key).matches()
                            && isValidMemberValue(memberValue)
                            && keys.add(key);
                }
            }
        }
        return valid;
    }

    private static boolean isValidMemberValue(final String value) {
        boolean valid = value.length() <= MAX_VALUE_LENGTH;
        if (valid && !value.isEmpty()) {
            valid = value.charAt(0) != ' ' && value.charAt(value.length() - 1) != ' ';
        }
        valid = valid && value.chars().allMatch(character -> character == ' '
                || character >= 0x21 && character <= 0x2b
                || character >= 0x2d && character <= 0x3c
                || character >= 0x3e && character <= 0x7e);
        return valid;
    }

    private static String trimOptionalWhitespace(
            final String value, final boolean trimLeading, final boolean trimTrailing) {
        int start = 0;
        int end = value.length();
        while (trimLeading && start < end && isOptionalWhitespace(value.charAt(start))) {
            start++;
        }
        while (trimTrailing && end > start && isOptionalWhitespace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static boolean isOptionalWhitespace(final char character) {
        return character == ' ' || character == '\t';
    }
}