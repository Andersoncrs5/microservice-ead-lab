# 5. Traces: OTLP to Alloy, Alloy to Jaeger v2

Date: 2026-12-15 · Status: Accepted

## Context
Services export spans with OpenTelemetry (Micrometer Tracing bridge). The saga crosses Kafka, so the
trace context has to travel in record headers (the outbox row will store it as well).

## Decision
- Services send OTLP/HTTP to Alloy (`http://alloy:4318/v1/traces`), sampling 100%.
- Alloy batches and forwards OTLP/gRPC to Jaeger v2 with in-memory storage.
- `spring.kafka.template.observation-enabled` and `spring.kafka.listener.observation-enabled` are on, so
  producers write `traceparent` and consumers continue the trace.

## Consequences
- Alloy is the only collector: sampling or attribute changes happen in one place, and Jaeger can be swapped.
- Traces are lost when Jaeger restarts, which is fine for a lab.
- Jaeger is pinned to 2.20: from 2.21 on, Jaeger removed the v1 HTTP API (`/api/services`, `/api/traces`)
  that Grafana's Jaeger datasource still calls. Revisit when Grafana moves to the v3 API.
- The outbox broke the trace of each order at every hop; [ADR 20](0020-traces-across-the-outbox.md) fixed it.
