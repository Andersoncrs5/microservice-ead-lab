# 11. Grafana is provisioned from files

Date: 2026-12-15 · Status: Accepted

## Decision
- Datasources (VictoriaMetrics, Loki, Jaeger, Alertmanager) come from `infra/grafana/provisioning`, with fixed UIDs.
  Loki has a derived field from `traceId` to Jaeger; Jaeger has a trace-to-logs query on Loki.
- Dashboards are JSON files in `infra/grafana/dashboards` (folder "Lab"): Services overview, JVM, Resilience4j,
  Kafka, Postgres, Logs.
- Anonymous users get Viewer; `admin/admin` by default for editing.

## Consequences
- A fresh `up` shows working dashboards with nothing to click. Edits made in the UI must be exported back to
  the JSON files to survive.
