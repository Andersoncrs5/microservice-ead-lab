package com.lab.eda.inventory.messaging;

import com.lab.eda.inventory.entities.OutboxEvent;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Puts the publication of an event back in the trace that created it.
 *
 * <p>The publisher runs in a scheduled task, which has a trace of its own, and KafkaTemplate writes the current trace
 * over the traceparent header. Without this, every event would leave with the trace of the task.
 */
@Component
class OutboxTracing {

    private static final String TRACEPARENT = "traceparent";

    private final Tracer tracer;
    private final Propagator propagator;

    OutboxTracing(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** Runs the action in the trace of the event, or in the current one if the event has none. */
    <T> T inTraceOf(OutboxEvent event, Supplier<T> action) {
        String traceparent = event.getTraceparent();
        if (traceparent == null || traceparent.isBlank()) {
            return action.get();
        }
        Span span = propagator
                .extract(event, (carrier, key) -> TRACEPARENT.equalsIgnoreCase(key) ? traceparent : null)
                .name("outbox publish " + event.getEventType())
                .start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            return action.get();
        } finally {
            span.end();
        }
    }
}
