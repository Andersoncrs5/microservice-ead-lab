#!/bin/bash
# Creates the event topics once the broker is up. Auto topic creation is off on the broker,
# so a topic that is not listed here does not exist (ADR-0008).
set -euo pipefail

BOOTSTRAP="${KAFKA_BOOTSTRAP:-kafka:9092}"
PARTITIONS="${TOPIC_PARTITIONS:-3}"
KT=/opt/kafka/bin/kafka-topics.sh

# One topic per aggregate; the event type travels in a record header. Failed events go to dead-letters (ADR-0014).
TOPICS=(
  order-events
  inventory-events
  payment-events
  delivery-events
  dead-letters
)

for topic in "${TOPICS[@]}"; do
  "$KT" --bootstrap-server "$BOOTSTRAP" --create --if-not-exists \
    --topic "$topic" --partitions "$PARTITIONS" --replication-factor 1
done

"$KT" --bootstrap-server "$BOOTSTRAP" --list
