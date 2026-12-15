# 6. One Postgres, one schema and one user per service, tables by JPA

Date: 2026-12-15 · Status: Accepted

## Context
Each service owns its data (outbox, inbox, saga state; DLQ in order-api) but a database server per service is heavy on a laptop.

## Decision
- One `postgres:18-alpine` instance (pinned patch version), database `lab`.
- `infra/postgres/01-schemas.sh` creates, on the first start of an empty volume, a schema and a login role per
  service (`order_api`, `payment_ms`, `inventory_ms`, `delivery_ms`, `notification_ms`). The role owns its schema,
  has it as `search_path`, and has no rights on `public` or on other schemas.
- No migration tool: tables are created by Hibernate (`ddl-auto: update`) with `hibernate.default_schema` set to
  the service schema.
- A read-only `exporter` role with `pg_monitor` feeds `postgres_exporter`.

## Consequences
- A service cannot read another service's tables, even by mistake.
- `ddl-auto: update` never drops or renames columns; a schema change that needs that means recreating the volume.
- The init script only runs on an empty volume: `docker compose down -v` to re-run it.
