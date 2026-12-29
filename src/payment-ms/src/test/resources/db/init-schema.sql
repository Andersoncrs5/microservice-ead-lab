-- Mirrors infra/postgres/01-schemas.sh: the service role owns its schema and has it as search_path.
CREATE SCHEMA payment_ms;
ALTER ROLE CURRENT_USER SET search_path = payment_ms;
