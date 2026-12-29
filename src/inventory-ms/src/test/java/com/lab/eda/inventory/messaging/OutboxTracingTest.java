package com.lab.eda.inventory.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.assertArg;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.lab.eda.inventory.entities.OutboxEvent;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("OutboxTracing")
class OutboxTracingTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String PARENT_ID = "00f067aa0ba902b7";
    private static final String TRACEPARENT = "00-" + TRACE_ID + "-" + PARENT_ID + "-01";

    private final SpanProcessor spans = spanProcessor();
    private final SdkTracerProvider provider =
            SdkTracerProvider.builder().addSpanProcessor(spans).build();
    private final io.opentelemetry.api.trace.Tracer otelTracer = provider.get("test");
    private final Tracer tracer = new OtelTracer(otelTracer, new OtelCurrentTraceContext(), event -> {});
    private final OutboxTracing outboxTracing = new OutboxTracing(
            tracer, new OtelPropagator(ContextPropagators.create(W3CTraceContextPropagator.getInstance()), otelTracer));

    @AfterEach
    void closeProvider() {
        provider.close();
    }

    @Test
    void continuesTheTraceOfTheEventAndGoesBackToTheOneOfTheTask() {
        Span task = tracer.nextSpan().name("task").start();

        try (Tracer.SpanInScope ignored = tracer.withSpan(task)) {
            assertThat(outboxTracing.inTraceOf(event(TRACEPARENT), this::currentTraceId))
                    .isEqualTo(TRACE_ID);
            assertThat(currentTraceId()).isEqualTo(task.context().traceId());
            verify(spans).onEnd(assertArg((ReadableSpan span) -> {
                assertThat(span.getName()).isEqualTo("outbox publish Tested");
                assertThat(span.getSpanContext().getTraceId()).isEqualTo(TRACE_ID);
                assertThat(span.getParentSpanContext().getSpanId()).isEqualTo(PARENT_ID);
            }));
        } finally {
            task.end();
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = " ")
    void staysInTheCurrentTraceWhenTheEventHasNone(String traceparent) {
        Span task = tracer.nextSpan().name("task").start();

        try (Tracer.SpanInScope ignored = tracer.withSpan(task)) {
            assertThat(outboxTracing.inTraceOf(event(traceparent), this::currentTraceId))
                    .isEqualTo(task.context().traceId());
        } finally {
            task.end();
        }
    }

    /** Without a processor that listens, the SDK creates spans that record nothing. */
    private static SpanProcessor spanProcessor() {
        SpanProcessor processor = mock(SpanProcessor.class);
        when(processor.isStartRequired()).thenReturn(true);
        when(processor.isEndRequired()).thenReturn(true);
        when(processor.shutdown()).thenReturn(CompletableResultCode.ofSuccess());
        return processor;
    }

    private String currentTraceId() {
        return tracer.currentSpan().context().traceId();
    }

    private static OutboxEvent event(String traceparent) {
        OutboxEvent event = new OutboxEvent();
        event.setEventType("Tested");
        event.setTraceparent(traceparent);
        return event;
    }
}
