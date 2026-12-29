# 19. Continuous profiling with Pyroscope

Date: 2026-12-29 · Status: Accepted

## Context
Metrics say that a service uses too much CPU and traces say in which operation. Neither shows the method.

## Decision
- The Pyroscope Java agent (async-profiler) sends CPU, allocation and lock profiles every 10s.
- The agent is in the image, downloaded at build time with a fixed version and checksum. It only runs when
  `JAVA_TOOL_OPTIONS` names it, which the Compose file does. An empty `PROFILER_AGENT` in `infra/.env` turns it off.
- CPU uses the `itimer` event, which needs no kernel permission, so the services stay unprivileged.
- Grafana has the datasource and a dashboard with the three flame graphs.

## Consequences
- The profiler is always on in Compose and costs some CPU and memory.
- No link from a span to its profile: Grafana offers it from Tempo, and the lab uses Jaeger (ADR 0005). The service name
  and the time range connect them.
- `--enable-native-access=ALL-UNNAMED` is set because Java 25 warns about the native library of the agent.
