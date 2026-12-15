# 4. Logs: JSON on stdout, Alloy ships container logs to Loki

Date: 2026-12-15 · Status: Accepted

## Context
Logs could be exported by OTLP (OpenTelemetry Logback appender) or read from container output.

## Decision
- Services log Logstash-format JSON to stdout (`logging.structured.format.console: logstash`).
  Micrometer Tracing puts `traceId` and `spanId` in the MDC, so they appear in every line inside a span.
- Alloy discovers containers through the Docker socket, labels streams with the Compose `service`
  name, and for the Spring services lifts `level` to a label and `trace_id`/`span_id` to structured metadata.
- Loki runs single-binary on the filesystem, 72h retention. OTLP log export is disabled.

## Consequences
- No logging code in the services; Kafka, Postgres and every other container are collected too.
- Grafana links a log line to its trace in Jaeger by `traceId`, and a trace back to its logs.
- Alloy needs read access to `/var/run/docker.sock`.
