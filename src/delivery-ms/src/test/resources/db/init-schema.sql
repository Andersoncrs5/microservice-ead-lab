-- Mirrors infra/postgres/01-schemas.sh: the service role owns its schema and has it as search_path.
CREATE SCHEMA delivery_ms;
ALTER ROLE CURRENT_USER SET search_path = delivery_ms;
