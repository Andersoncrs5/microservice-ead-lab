# 18. Container metrics from the cAdvisor inside Alloy

Date: 2026-12-29 · Status: Accepted

## Context
Services run with `mem_limit: 768m`. The JVM metrics do not show native memory, throttling or an OOM kill, and nothing
measured Kafka, Postgres or the observability stack itself.

## Decision
- Use `prometheus.exporter.cadvisor`, embedded in Alloy, instead of one more container.
- Keep only the containers of this Compose project, labelled with the Compose `service` name like every other metric.
- Drop the container id: it changes when a container is recreated and would start new series.

## Consequences
- Alloy runs privileged and mounts `/`, `/sys`, `/var/run` and `/var/lib/docker` read-only. That is acceptable on a
  development machine and not in production, where cAdvisor belongs to the node (the kubelet has it).
- Restarts come from `process_start_time_seconds` of each service, which also catches a JVM that restarts in the same
  container.
