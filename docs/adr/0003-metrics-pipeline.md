# 3. Metrics: Alloy scrapes, VictoriaMetrics stores

Date: 2026-12-15 · Status: Accepted

## Context
Services already ship `micrometer-registry-prometheus`; `spring-boot-starter-opentelemetry` also brings an OTLP
metrics registry. The Kafka and Postgres exporters can only be scraped. VictoriaMetrics replaces Prometheus.

## Decision
- Grafana Alloy scrapes `/actuator/prometheus` of each service, `kafka-exporter`, `postgres-exporter`
  and the observability components every 15s, and remote-writes to VictoriaMetrics single-node (15 days retention).
- Each target gets a `service` label; Micrometer adds `application`.
- OTLP metric push from the services is disabled (`management.otlp.metrics.export.enabled: false`).
- `http.server.requests` publishes a histogram, so p95 latency can be computed.

## Consequences
- One path for every metric, and a target that is down shows as `up == 0`.
- Grafana talks to VictoriaMetrics through the Prometheus datasource type (PromQL/MetricsQL).

Later decisions added business metrics ([ADR 15](0015-business-metrics.md)), containers
([ADR 18](0018-container-metrics.md)) and metrics made from spans ([ADR 20](0020-traces-across-the-outbox.md)).
