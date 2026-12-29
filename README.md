# microservice-ead-lab

[![CI](https://github.com/Andersoncrs5/microservice-ead-lab/actions/workflows/ci.yml/badge.svg)](https://github.com/Andersoncrs5/microservice-ead-lab/actions/workflows/ci.yml)
[![CodeQL](https://github.com/Andersoncrs5/microservice-ead-lab/actions/workflows/codeql.yml/badge.svg)](https://github.com/Andersoncrs5/microservice-ead-lab/actions/workflows/codeql.yml)

A lab for event-driven microservices: five Spring Boot 4.2 / Java 25 services process an order through Kafka, with
everything needed to watch them work, load them and break them on one machine.

- **Reliable messaging**: transactional outbox and inbox, retries, dead letters that can be reprocessed
- **Choreographed saga** with compensation: a failed delivery refunds the payment and gives the stock back
- **Resilience4j** around the payment gateway, the carrier, the mail server and Kafka
- **Observability**: metrics, logs, traces and profiles in Grafana, with alerts
- **Load and failures on demand**: k6, WireMock and Toxiproxy

## How an order flows

```mermaid
flowchart LR
    client([Client]) -->|POST /orders| order[order-api]
    order -->|OrderCreated| inventory[inventory-ms]
    inventory -->|StockReserved| payment[payment-ms]
    payment -->|PaymentApproved| delivery[delivery-ms]
    delivery -->|DeliveryScheduled| order
    order -->|OrderConfirmed / OrderCancelled| notification[notification-ms]
```

Every arrow between services is a Kafka event. No service calls another, and each has its own database schema. An
order starts as `PENDING` and ends as `CONFIRMED` or `CANCELLED`. The failure paths, the topics and the content of each
event are in [docs/events.md](docs/events.md).

## Run

You need Docker with Compose, and about 6 GB of free memory.

```bash
docker compose -f infra/docker-compose.yml up -d --build
```

The inventory starts empty and has no API to add products, so load the 20 sample products first:

```bash
docker compose -f infra/docker-compose.yml --profile load run --rm seed
```

Then create an order and follow it with the `id` of the answer:

```bash
curl -s localhost:8081/orders -H 'Content-Type: application/json' -d '{
  "customerId": "7b0d4c1e-6f0a-4c7e-9a57-0d8f5b1f2a11",
  "items": [{"productId": "00000000-0000-0000-0000-000000000001", "quantity": 2, "unitPrice": 19.99}]
}'
curl -s localhost:8081/orders/<id>
```

It is confirmed within about ten seconds, because each outbox publishes every two seconds. The e-mail to the customer
is in Mailpit.

| What | URL |
|------|-----|
| order-api, with its API docs | http://localhost:8081/docs |
| Grafana, dashboards in the folder "Lab" (admin/admin) | http://localhost:3000 |
| Jaeger | http://localhost:16686 |
| Pyroscope | http://localhost:4040 |
| Kafka UI | http://localhost:8090 |
| Mailpit | http://localhost:8025 |
| VictoriaMetrics · vmalert · Alertmanager | http://localhost:8428 · http://localhost:8880 · http://localhost:9093 |
| Alloy | http://localhost:12345 |

payment-ms, inventory-ms, delivery-ms and notification-ms listen on 8082 to 8085 and expose only `/actuator`.

To run a service from the IDE, stop its container and start it with no configuration: the defaults point to
`localhost` (Postgres `5432`, Kafka `9094`, OTLP `4318`). Passwords and tuning options are in
[infra/.env.example](infra/.env.example); copy it to `infra/.env` to change them.

`docker compose -f infra/docker-compose.yml down` stops everything. Add `-v` to erase the data too.

## Load it and break it

```bash
docker compose -f infra/docker-compose.yml --profile load run --rm k6
```

sends bursts of orders for about four minutes. To cause failures, start the stack with `infra/chaos.env` and pick one:

```bash
docker compose -f infra/docker-compose.yml --env-file infra/chaos.env up -d --build
infra/chaos/chaos.sh carrier decline    # the saga refunds the payment and gives the stock back
infra/chaos/chaos.sh kafka down         # orders are still accepted and wait in the outbox
infra/chaos/chaos.sh reset
```

[docs/load-and-failures.md](docs/load-and-failures.md) lists every failure and what to expect from it.

## Develop

Each service is an independent Maven project. From its folder:

```bash
./mvnw spotless:apply   # formats the code
./mvnw verify           # what CI runs
```

`verify` runs the unit and integration tests (Testcontainers, so Docker must be running), SpotBugs, PMD/CPD and the
coverage gate of 60%.

## Documentation

- [Events and saga](docs/events.md): topics, events, headers and compensation
- [Observability](docs/observability.md): what each dashboard answers, the metrics of the services, and what to do
  about each alert
- [Load and failures](docs/load-and-failures.md): k6, WireMock and Toxiproxy
- [Architecture decisions](docs/adr/README.md): why things are the way they are

## Layout

| Folder | Content |
|--------|---------|
| `src/<service>` | One Maven project and one Dockerfile per service |
| `infra/` | Compose file and the configuration of everything it starts |
| `infra/chaos/`, `infra/k6/` | Failures on demand and the load test |
| `config/quality/` | SpotBugs and PMD rules shared by all services |
| `docs/` | Guides and architecture decisions |
| `.github/` | CI, CodeQL and Dependabot |
