# 7. Kafka: one KRaft node with the official image

Date: 2026-12-15 · Status: Accepted

## Context
The lab needs Kafka for local tests only. Bitnami images stopped being free in 2025.

## Decision
- `apache/kafka` (pinned), one node acting as broker and controller (KRaft, no ZooKeeper), fixed `CLUSTER_ID`.
- Internal listener `kafka:9092`, host listener `localhost:9094`, replication factors 1.
- kafbat `kafka-ui` on `:8090`.
- In Kubernetes the cluster will have 3 nodes managed by Strimzi (separate ADR).

## Consequences
- Light enough for a laptop; replication and broker failover cannot be shown in Compose.
