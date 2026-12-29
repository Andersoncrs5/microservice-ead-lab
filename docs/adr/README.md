# Architecture Decision Records

Each record explains one decision: the context, what was chosen and what it costs. A record is not rewritten when things
change. It gets a note, or a newer record that amends it. To add one, copy the structure of the last and take the next
number.

| # | Decision |
|---|----------|
| [0001](0001-single-compose-file.md) | One docker-compose file for the whole lab |
| [0002](0002-container-images.md) | Multi-stage Dockerfile per service on Temurin 25 Alpine |
| [0003](0003-metrics-pipeline.md) | Metrics: Alloy scrapes, VictoriaMetrics stores |
| [0004](0004-logs-pipeline.md) | Logs: JSON on stdout, Alloy ships container logs to Loki |
| [0005](0005-traces-pipeline.md) | Traces: OTLP to Alloy, Alloy to Jaeger v2 |
| [0006](0006-postgres-schema-per-service.md) | One Postgres, one schema and one user per service, tables by JPA |
| [0007](0007-kafka-single-node-kraft.md) | Kafka: one KRaft node with the official image |
| [0008](0008-topics-created-by-init-container.md) | Topics are created by kafka-init; auto-create is off |
| [0009](0009-exporters.md) | kafka-exporter and postgres_exporter, no JMX exporter yet |
| [0010](0010-alerting.md) | Alerting with vmalert and Alertmanager |
| [0011](0011-grafana-as-code.md) | Grafana is provisioned from files |
| [0012](0012-config-and-versions.md) | Configuration by environment variables, pinned image versions |
| [0013](0013-ci-pipeline.md) | CI on GitHub Actions: per-service matrix, quality gates, no external services |
| [0014](0014-dead-letters.md) | One dead-letters topic, stored and managed by order-api |
| [0015](0015-business-metrics.md) | Business metrics, and alerts on symptoms |
| [0016](0016-failures-on-demand.md) | Failures on demand with WireMock and Toxiproxy |
| [0017](0017-load-test.md) | Load test with k6, in a Compose profile |
| [0018](0018-container-metrics.md) | Container metrics from the cAdvisor inside Alloy |
| [0019](0019-continuous-profiling.md) | Continuous profiling with Pyroscope |
| [0020](0020-traces-across-the-outbox.md) | One trace per order, and metrics made from spans |
