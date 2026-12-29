-- Products for the load test; the ids are the ones infra/k6/orders.js orders.
-- Running it again refills the stock.
INSERT INTO products (id, version, created_at, updated_at, name, available_qty, reserved_qty)
SELECT ('00000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid, 0, now(), now(), 'Load test product ' || n, 1000000, 0
FROM generate_series(1, 20) AS n
UNION ALL
SELECT '00000000-0000-0000-0000-999999999999', 0, now(), now(), 'Load test product without stock', 0, 0
ON CONFLICT (id) DO UPDATE
SET available_qty = EXCLUDED.available_qty, version = products.version + 1, updated_at = now();
