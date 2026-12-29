# 20. One trace per order, and metrics made from spans

Date: 2026-12-29 · Status: Accepted

## Context
The outbox stored the `traceparent` of the request (ADR 0005), but the publisher runs in a scheduled task with a trace
of its own, and `KafkaTemplate` adds that one as a second header. Consumers follow the last header, so each hop of the
saga was a separate trace.

## Decision
- `OutboxTracing` restores the stored trace around the send, under a span named `outbox publish <event>`.
- Alloy turns spans into metrics: `spanmetrics` (rate, errors and duration per operation) and `servicegraph` (who calls
  whom). They go to VictoriaMetrics.
- A server that sends no spans, such as the payment gateway, is named after the host that the client called.

## Consequences
- One trace shows the whole order, including the time each event waited in the outbox.
- The trace no longer shows that one run of the task published several events.
- The metrics depend on 100% sampling. With less, Alloy would have to compute them before the sampling.
- The service graph pairs a sent event with one consumer only, so its volumes are low when two services read a topic.
