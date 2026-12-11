package com.bank.management.common.web.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Task 6.2: the trace headers saved with an outbox event come back exactly. */
class TraceContextTest {
    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Test
    void headersComeBackAsTheyWere() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("traceparent", TRACEPARENT);
        // A tracestate value has '=' inside: only the first '=' splits name and value.
        headers.put("tracestate", "vendor=a=b,other=c");

        String text = TraceContext.encode(headers);

        assertThat(text).isEqualTo("traceparent=" + TRACEPARENT + "\ntracestate=vendor=a=b,other=c\n");
        assertThat(TraceContext.decode(text)).isEqualTo(headers);
    }

    @Test
    void noTraceIsSavedAsNull() {
        assertThat(TraceContext.encode(Map.of())).isNull();
        assertThat(TraceContext.decode(null)).isEmpty();
    }

    @Test
    void aTraceTooLongForTheColumnIsDroppedNotAnError() {
        assertThat(TraceContext.encode(Map.of("baggage", "x".repeat(TraceContext.MAX_LENGTH)))).isNull();
    }

    @Test
    void aValueThatWouldBreakTheLinesMeansNoTraceNotAnError() {
        assertThat(TraceContext.encode(Map.of("bad", "two\nlines"))).isNull();
    }
}
