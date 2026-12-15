#!/bin/sh
# Runs once, on the first start of an empty data volume (docker-entrypoint-initdb.d).
# One schema + one user per service; each user can only touch its own schema (ADR-0006).
# Tables are created by each service through JPA (ddl-auto: update).
set -eu

create_service() {
  name="$1"; password="$2"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<SQL
CREATE ROLE ${name} LOGIN PASSWORD '${password}';
CREATE SCHEMA ${name} AUTHORIZATION ${name};
ALTER ROLE ${name} SET search_path = ${name};
REVOKE ALL ON SCHEMA public FROM ${name};
SQL
}

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<SQL
REVOKE ALL ON SCHEMA public FROM PUBLIC;
REVOKE CREATE ON DATABASE ${POSTGRES_DB} FROM PUBLIC;
SQL

create_service order_api        "${ORDER_API_DB_PASSWORD}"
create_service payment_ms       "${PAYMENT_MS_DB_PASSWORD}"
create_service inventory_ms     "${INVENTORY_MS_DB_PASSWORD}"
create_service delivery_ms      "${DELIVERY_MS_DB_PASSWORD}"
create_service notification_ms  "${NOTIFICATION_MS_DB_PASSWORD}"

# Read-only monitoring user for postgres_exporter.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<SQL
CREATE ROLE exporter LOGIN PASSWORD '${EXPORTER_DB_PASSWORD}';
GRANT pg_monitor TO exporter;
SQL
