# microservice-ead-lab

[![CI](https://github.com/Andersoncrs5/microservice-ead-lab/actions/workflows/ci.yml/badge.svg)](https://github.com/Andersoncrs5/microservice-ead-lab/actions/workflows/ci.yml)
[![CodeQL](https://github.com/Andersoncrs5/microservice-ead-lab/actions/workflows/codeql.yml/badge.svg)](https://github.com/Andersoncrs5/microservice-ead-lab/actions/workflows/codeql.yml)

Event-driven microservices lab: Spring Boot 4.2 / Java 25 services talking through Kafka, with outbox/inbox,
a choreographed saga, Resilience4j and a full observability stack.

## Run

```bash
docker compose -f infra/docker-compose.yml up -d --build
```

| What | URL |
|------|-----|
| Grafana (dashboards in folder "Lab", admin/admin) | http://localhost:3000 |
| Jaeger | http://localhost:16686 |
| Kafka UI | http://localhost:8090 |
| VictoriaMetrics / vmalert / Alertmanager | http://localhost:8428 · http://localhost:8880 · http://localhost:9093 |
| Alloy | http://localhost:12345 |
| Mailpit | http://localhost:8025 |
| order-api · payment-ms · inventory-ms · delivery-ms · notification-ms | :8081 · :8082 · :8083 · :8084 · :8085 |

From the IDE, services use `localhost` defaults: Postgres `5432`, Kafka `9094`, OTLP `4318`.

`docker compose -f infra/docker-compose.yml down -v` wipes all data (and re-runs the Postgres init script next time).

## Quality checks

From a service folder, `./mvnw spotless:apply` formats the code and `./mvnw verify` runs what CI runs: tests
(Testcontainers, needs Docker), SpotBugs, PMD/CPD and the JaCoCo coverage gate. See [ADR 0013](docs/adr/0013-ci-pipeline.md).

## Layout

- `src/<service>`: one Maven project and one Dockerfile per service
- `infra/`: compose file and the config of Postgres, Kafka, Alloy, Loki, VictoriaMetrics/vmalert, Alertmanager, Grafana
- `config/quality/`: SpotBugs and PMD rules shared by all services
- `.github/`: CI, CodeQL and Dependabot
- `docs/adr/`: architecture decisions
