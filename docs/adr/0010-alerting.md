# 10. Alerting with vmalert and Alertmanager

Date: 2026-12-15 · Status: Accepted

## Context
Resilience4j is the main focus of the lab, so its state changes should be visible as alerts.

## Decision
- `vmalert` evaluates `infra/victoriametrics/alerts.yml` every 15s against VictoriaMetrics and writes alert state back.
- Alertmanager receives the alerts and sends them nowhere (`null` receiver); they are seen in its UI (`:9093`)
  and in Grafana through an Alertmanager datasource.
- Starting rules: service down, 5xx ratio, heap usage, circuit breaker open / half-open too long / high failure
  rate, retries exhausted, Kafka broker down, consumer lag, Postgres down, Postgres connections.

## Consequences
- Rules live in Git next to the dashboards. Adding a real receiver (Slack, e-mail via Mailpit) is a config change.
- [ADR 15](0015-business-metrics.md) added rules for the saga, the outbox and dead letters. What to do about each alert
  is in [observability.md](../observability.md#alerts).
