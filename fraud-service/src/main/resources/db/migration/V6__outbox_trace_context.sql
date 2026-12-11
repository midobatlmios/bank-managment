-- Task 6.2: the trace headers of the request that wrote the event (usually one "traceparent=..."
-- line). The outbox publisher sends the event later, from its own timer, so it reads the trace from
-- here and the consumers continue the same trace. NULL: the event was written outside any trace.
ALTER TABLE outbox_events
    ADD COLUMN trace_context VARCHAR(1000) NULL;
