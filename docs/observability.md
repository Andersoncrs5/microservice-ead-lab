# Observability

```mermaid
flowchart LR
    services[Services] -->|metrics| alloy[Alloy]
    services -->|logs| alloy
    services -->|traces| alloy
    services -->|profiles| pyroscope[Pyroscope]
    exporters[Kafka and Postgres exporters] --> alloy
    docker[Containers] -->|cAdvisor| alloy
    k6 --> vm
    alloy -->|metrics| vm[VictoriaMetrics]
    alloy -->|metrics made from spans| vm
    alloy --> loki[Loki]
    alloy --> jaeger[Jaeger]
    vm --> vmalert --> alertmanager[Alertmanager]
    vm & loki & jaeger & pyroscope & alertmanager --> grafana[Grafana]
```

## Which dashboard to open

They are in the Grafana folder "Lab" (http://localhost:3000).

| Question | Dashboard |
|----------|-----------|
| Are orders being completed? How long do they take? Why are they cancelled? | Orders and saga |
| Are events stuck? Which ones failed? | Outbox and dead letters |
| Is a service slow or failing over HTTP? | Services overview |
| Did a circuit breaker open? Are retries giving up? | Resilience4j |
| Which operation is slow, and who calls whom? | Traces (RED per span) |
| Is a container short of CPU or memory? Did it restart? | Containers |
| What is the JVM doing? | JVM |
| Which method uses the CPU, allocates memory or holds a lock? | Profiles |
| Are consumers behind? | Kafka |
| Is the database the problem? | Postgres |
| What did the services write? | Logs |
| How is the load test going? | Load test (k6) |
| Can I trust what I see? | Observability pipeline |

## Follow one order

The whole saga is one trace. In Jaeger, choose `order-api` and the operation `http post /orders`. Each
`outbox publish …` span is a service sending an event; the empty space before it is the time the event waited in the
outbox.

Every log line has the `traceId`. In Grafana, a line in Loki links to its trace, and a span links to its logs.

## Metrics of the services

On top of what Spring Boot, Resilience4j and Spring Kafka already publish:

| Metric | Labels | Service | Meaning |
|--------|--------|---------|---------|
| `order_saga_duration_seconds` | `outcome`, `cause` | order-api | From the creation of an order to its end. `cause` is the event that ended it |
| `dead_letters_pending` | | order-api | Dead letters waiting for a decision |
| `dead_letters_recorded_total` | `origin_topic`, `consumer_group` | order-api | Events that could not be processed |
| `payment_amount` | `status` | payment-ms | Number and value of the payments |
| `stock_units` | `state` | inventory-ms | Units `available` and `reserved` |
| `notifications_total` | `event_type`, `status` | notification-ms | E-mails sent and failed |
| `outbox_pending` | | all but notification-ms | Events waiting to be published |
| `outbox_oldest_pending_age_seconds` | | all but notification-ms | How long the oldest one has waited |
| `outbox_publish_delay_seconds` | `event_type` | all but notification-ms | From the commit to Kafka |
| `outbox_publish_failures_total` | `event_type` | all but notification-ms | Failed attempts to publish |

Alloy adds `traces_spanmetrics_*` (rate, errors and duration of each span) and `traces_service_graph_*` (calls between
services).

## Alerts

Rules are in [infra/victoriametrics/alerts.yml](../infra/victoriametrics/alerts.yml). They appear in Alertmanager
(http://localhost:9093) and Grafana, and are not sent anywhere.

| Alert | What it usually means | What to do |
|-------|-----------------------|------------|
| `ServiceDown`, `ServiceRestarted` | The service crashed or was redeployed | Read its last logs; check for `ContainerOomKilled` |
| `HighHttp5xxRate` | order-api cannot reach Postgres, or a bug | Look for errors in Logs |
| `HighHeapUsage`, `ContainerMemoryNearLimit` | A leak, or too much load | See allocations in Profiles |
| `ContainerOomKilled` | The container passed its 768 MB | Same as above, or raise `mem_limit` |
| `DatabasePoolExhausted` | Slow transactions, often an external call inside one | Compare with Resilience4j and Postgres |
| `CircuitBreakerOpen`, `CircuitBreakerHighFailureRate` | A dependency is failing | Fix the dependency; the breaker closes by itself |
| `CircuitBreakerHalfOpenTooLong` | Too few calls to decide | Nothing, if there is no traffic |
| `RetriesExhausted` | Failures outlasted the retries | Expect dead letters |
| `DeadLettersPending` | Events that need a decision | Fix the cause, then [reprocess](events.md#when-an-event-cannot-be-processed) |
| `OutboxStuck`, `OutboxBacklog` | Kafka is unreachable, or orders arrive faster than the outbox publishes | Check Kafka; raise `OUTBOX_BATCH_SIZE` |
| `SagaSlow` | A backlog somewhere in the saga | Compare the outbox of each service with the consumer lag |
| `SagaHighCancelRate` | Refused payments, refused deliveries or no stock | See the causes in Orders and saga |
| `KafkaConsumerLagHigh` | A consumer is slower than the producers | The consumer group tells which service |
| `KafkaBrokerDown`, `PostgresDown` | The container is down | `docker compose ps` and its logs |
| `PostgresTooManyConnections`, `PostgresDeadlocks` | Concurrency in the database | See Postgres |
| `ObservabilityDown` | A blind spot: other alerts may not fire | See Observability pipeline |

## Limits

- Jaeger keeps traces in memory; a restart erases them.
- There is no link from a span to its profile: Grafana offers it only from Tempo. Open Profiles for the same service
  and time range instead.
- The service graph pairs each sent event with one consumer. When two services read the same topic, only one gets the
  call, so use it to see who talks to whom and not for exact volumes.
