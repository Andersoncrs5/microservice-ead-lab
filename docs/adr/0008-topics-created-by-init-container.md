# 8. Topics are created by kafka-init; auto-create is off

Date: 2026-12-15 · Status: Accepted, amended by [ADR 14](0014-dead-letters.md)

## Context
Topics could come from broker auto-create, from `NewTopic` beans in each service, or from one script.

## Decision
- `auto.create.topics.enable=false` on the broker.
- A one-shot `kafka-init` container runs `infra/kafka/create-topics.sh` (`--if-not-exists`, 3 partitions) after the
  broker is healthy; services start only after it completes.
- One topic per aggregate: `order-events`, `inventory-events`, `payment-events`, `delivery-events`.
  The event type goes in a record header; the key is the order id, so one order's events stay ordered.
- The DLQ is a table owned by order-api, not a topic.
  *Amended:* failed events now travel through a `dead-letters` topic to reach that table.

## Consequences
- All topics are listed in one file, and a misspelled topic name fails instead of creating a topic.
- Adding a topic means editing the script and re-running `kafka-init`.
