# 9. kafka-exporter and postgres_exporter, no JMX exporter yet

Date: 2026-12-15 · Status: Accepted

## Decision
- `danielqsj/kafka-exporter` for brokers, topic offsets and consumer-group lag (what the saga cares about).
- `prometheuscommunity/postgres-exporter` with the `exporter` role.
- The JMX exporter (broker internals) is left out: it needs a custom broker image. It can be added later.
- Services' own Kafka client metrics come from Micrometer (`spring_kafka_template_*`, `spring_kafka_listener_*`).
