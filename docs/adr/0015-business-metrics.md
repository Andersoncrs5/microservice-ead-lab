# 15. Business metrics, and alerts on symptoms

Date: 2026-12-29 · Status: Accepted

## Context
The metrics of Spring say if a service is alive and fast. They do not say if orders are being completed: with a stuck
outbox, every service looks healthy.

## Decision
- Each service measures its own part with Micrometer: duration and outcome of the saga, outbox backlog and age, dead
  letters, payments, stock and notifications. The list is in [observability.md](../observability.md).
- Gauges that need a query (outbox, dead letters, stock) are refreshed by a schedule and not by the scrape, so a slow
  database cannot hang the scrape.
- Labels have few possible values. Ids of orders or products never become labels; traces and logs have them.
- Alerts look first at what the customer notices (slow or cancelled orders, stuck events), then at causes.

## Consequences
- The gauges are up to 5s old, plus the scrape interval.
- The outbox metrics are the same class in four services, like the rest of the outbox code.
- Histograms cost series: they are enabled only for the timers that a dashboard shows as percentiles.
