package com.bank.management.common.web.outbox;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The trace headers of the request that wrote an event, saved in {@code outbox_events.trace_context}
 * (task 6.2). Usually one line: {@code traceparent=00-<trace id>-<span id>-01} (W3C).
 *
 * <p><b>Why save them at all.</b> The event leaves later, from the publisher's own timer thread, where
 * the request's trace is long gone. Without these headers every RabbitMQ consumer would start a new,
 * unrelated trace, and Zipkin could not show one transfer as one story.
 *
 * <p>Plain {@code name=value} lines, not JSON: the values never contain a line break, and the publisher
 * then needs no JSON library to read them back.
 */
final class TraceContext {
    /** {@code traceparent} is 55 characters; this leaves room for {@code tracestate} and baggage. */
    static final int MAX_LENGTH = 1000;

    private TraceContext() {
    }

    /** Null when there is nothing to save (no trace) or it is too long to keep. */
    static String encode(Map<String, String> headers) {
        if (headers.isEmpty()) {
            return null;
        }
        // A trace is nice to have, never worth failing the business transaction for: anything that
        // doesn't fit (too long, a line break or '=' in the wrong place) means "no trace", not an error.
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, String> header : headers.entrySet()) {
            String name = header.getKey();
            String value = header.getValue();
            if (name.isEmpty() || name.indexOf('=') >= 0 || name.indexOf('\n') >= 0 || value.indexOf('\n') >= 0) {
                return null;
            }
            text.append(name).append('=').append(value).append('\n');
        }
        return text.length() <= MAX_LENGTH ? text.toString() : null;
    }

    static Map<String, String> decode(String text) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (text == null) {
            return headers;
        }
        for (String line : text.split("\n")) {
            int equals = line.indexOf('=');
            if (equals > 0) {
                // The first '=' only: a tracestate value may contain more of them.
                headers.put(line.substring(0, equals), line.substring(equals + 1));
            }
        }
        return headers;
    }
}
