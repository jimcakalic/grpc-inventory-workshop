package com.workshop.transport.telemetry;

import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Immutable, validated W3C Trace Context value carried across a gRPC call boundary.
 */
public record TraceParent(String value) {

    private static final Pattern TRACE_PARENT = Pattern.compile(
            "([0-9a-f]{2})-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})(.*)");

    /**
     * Validates one serialized traceparent value.
     *
     * @param value W3C traceparent header value
     */
    public TraceParent {
        Objects.requireNonNull(value, "value must not be null");
        if (!isValid(value)) {
            throw new IllegalArgumentException("traceparent must be a valid W3C value");
        }
    }

    /**
     * Parses untrusted external metadata without throwing for malformed values.
     *
     * @param value untrusted header value, possibly absent
     * @return the validated value or an empty result
     */
    public static Optional<TraceParent> parse(final String value) {
        return value != null && isValid(value) ? Optional.of(new TraceParent(value)) : Optional.empty();
    }

    private static boolean isValid(final String value) {
        final Matcher matcher = TRACE_PARENT.matcher(value);
        boolean valid = matcher.matches();
        if (valid) {
            final String version = matcher.group(1);
            final String traceId = matcher.group(2);
            final String parentId = matcher.group(3);
            final String suffix = matcher.group(5);
            final int numericVersion = Integer.parseInt(version, 16);
            final boolean validVersion = numericVersion != 255
                    && (numericVersion == 0 ? suffix.isEmpty() : isValidFutureSuffix(suffix));
            valid = validVersion
                    && !traceId.chars().allMatch(character -> character == '0')
                    && !parentId.chars().allMatch(character -> character == '0');
        }
        return valid;
    }

    private static boolean isValidFutureSuffix(final String suffix) {
        return suffix.isEmpty()
                || (suffix.length() > 1
                        && suffix.charAt(0) == '-'
                        && suffix.substring(1).chars().allMatch(character -> character >= 0x21 && character <= 0x7e));
    }
}