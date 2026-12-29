# 17. Load test with k6, in a Compose profile

Date: 2026-12-29 · Status: Accepted

## Context
Without traffic the dashboards are empty and the alerts cannot be tested. The interesting number is not the latency of
`POST /orders`, which only writes to the database, but how long the saga takes.

## Decision
- k6 runs from the Compose profile `load`, so a normal `up` ignores it.
- The load arrives at a fixed rate and does not slow down when the system does, as real customers would not.
- A second scenario follows some orders until they end and measures the saga from outside.
- Results go to VictoriaMetrics by remote write, next to the metrics of the services.
- A one-shot `seed` container inserts products with fixed ids by SQL, because no API creates products.
- The default peak is above what the outbox can publish, but low enough for the backlog to drain during the test.

## Consequences
- It found the ceiling of the lab: 20 events per 2s for each outbox, about 5 orders per second.
- `seed` writes to the schema of inventory-ms and has to follow its table.
- k6 deprecated the `experimental-prometheus-rw` output and will remove it in v3. Moving to its OpenTelemetry output
  needs a metrics pipeline in Alloy and changes the names in the dashboard.
- It is not a benchmark: k6 shares the machine with what it measures.
