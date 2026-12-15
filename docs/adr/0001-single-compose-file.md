# 1. One docker-compose file for the whole lab

Date: 2026-12-15 · Status: Accepted

## Context
The lab runs five Spring Boot services plus Kafka, Postgres and an observability stack on one laptop.
We could split infra and apps into separate files or use Compose profiles.

## Decision
A single `infra/docker-compose.yml` holds everything, with no profiles.
`docker compose -f infra/docker-compose.yml up -d --build` starts the whole lab.
Every infra port is also published on localhost, so a service can still be run from the IDE against it.

## Consequences
- One command, one file to read; matches how the author already works.
- Starting only the infra means naming the services (`docker compose up -d postgres kafka ...`).
- Kubernetes (`k8s/`) is out of scope here and gets its own ADRs.
