# 14. One dead-letters topic, stored and managed by order-api

Date: 2026-12-29 · Status: Accepted

## Context
order-api had a dead letter table and endpoints, but nothing wrote to it: Spring Kafka retried a failed event ten
times without waiting, logged it and moved on. The event was lost, in every service.

## Decision
- Every service has the same `KafkaErrorHandlingConfig`: three retries with exponential backoff (1s, 2s, 4s), then
  the event is published to the `dead-letters` topic with its original headers, key and body.
- Errors that cannot succeed later (invalid JSON, missing headers or ids) skip the retries.
- order-api consumes `dead-letters` and stores each event with its origin (topic, partition, offset, consumer group)
  and the root cause. `/dead-letters` lists, reprocesses and discards them.
- A body that is not JSON is stored as a JSON string, because the column is `jsonb`, and is sent back unchanged.
- order-api never dead-letters an event of `dead-letters` itself; it only logs it, to avoid a loop.

## Consequences
- While an event is being retried (up to 7s), the events behind it in the same partition wait.
- Reprocessing sends the event to its original topic, so every consumer group sees it again. The inbox makes that
  safe for the groups that had already processed it.
- An order whose event is in the dead letters stays `PENDING` until someone reprocesses it.
