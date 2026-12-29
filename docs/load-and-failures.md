# Load and failures

Two optional Compose profiles put the lab under stress. Neither runs in a normal `up`.

## Load with k6

```bash
docker compose -f infra/docker-compose.yml --profile load run --rm k6
```

It first fills the stock (`infra/k6/seed.sql`) and then runs two scenarios for three minutes, plus the time the last
orders need to end:

- **bursts**: 2 orders per second with two peaks of 15. The lab sustains about 5, so events pile up in the outboxes and
  drain afterwards. 80% of the orders are normal, 8% are above the limit of the payment gateway, 8% have no stock and
  4% are invalid.
- **probe**: one normal order per second, followed until the saga ends, to measure what a customer waits.

The run fails if more than 1% of the requests fail, if the p95 of `POST /orders` passes 500 ms, or if fewer than 95% of
the followed orders end within two minutes. Watch it in the dashboard "Load test (k6)".

| Goal | How |
|------|-----|
| A stronger peak | `BURST_RATE=40` before the command |
| Move the bottleneck from the outbox to the consumers | `OUTBOX_BATCH_SIZE=200` in the environment of `up` |
| Consumer lag | A slow gateway: `infra/chaos/chaos.sh payment slow` during the load |

With a peak of 40, expect `saga_finished` to fail: the last orders wait for minutes.

## Failures

`infra/chaos.env` puts two proxies between the services and what they depend on:

```mermaid
flowchart LR
    services[Services] --> toxiproxy[Toxiproxy] --> deps[(Postgres, Kafka, Mailpit)]
    payment[payment-ms] --> wiremock[WireMock as payment gateway and carrier]
    delivery[delivery-ms] --> wiremock
```

```bash
docker compose -f infra/docker-compose.yml --env-file infra/chaos.env up -d --build
infra/chaos/chaos.sh <target> <failure>
```

Use the same `--env-file` in every Compose command while in this mode, k6 included. Without it, Compose recreates the
services with their direct connections. To leave the mode, stop everything with the same file, or the proxies keep
running, and start again without it:

```bash
docker compose -f infra/docker-compose.yml --env-file infra/chaos.env down
docker compose -f infra/docker-compose.yml up -d
```

| Command | What to expect |
|---------|----------------|
| `payment decline` | Orders are cancelled and the stock comes back |
| `payment slow` | Orders still end, but slowly; under load, `payment-ms-group` falls behind |
| `payment error`, `payment timeout` | Retries, then the circuit breaker opens, then dead letters. Orders stay `PENDING` until they are reprocessed |
| `carrier decline` | Full compensation: payment refunded, stock released, order cancelled |
| `carrier slow`, `error`, `timeout` | Like the payment ones, in delivery-ms |
| `kafka down`, `kafka stuck` | order-api keeps accepting orders. They wait in the outbox and go on when Kafka is back |
| `postgres down` | order-api answers 500 and recovers alone |
| `postgres latency 300` | Everything slows down; watch the connection pools |
| `mailpit down` | Orders end normally; only the e-mails fail |

`status` shows what is broken and `reset` fixes everything. Failures also disappear when the containers restart.

### Try this: recover from a gateway outage

1. `infra/chaos/chaos.sh payment error`, then create some orders.
2. After about a minute the orders are still `PENDING`, `RetriesExhausted` and `DeadLettersPending` fire, and
   `GET /dead-letters` shows one `StockReserved` event per order.
3. `infra/chaos/chaos.sh payment ok`, then `POST /dead-letters/<id>/reprocess` for each.
4. The orders are confirmed.
