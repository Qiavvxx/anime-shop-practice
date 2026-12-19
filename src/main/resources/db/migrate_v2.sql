CREATE TABLE store_order_v2 (
    order_id INTEGER PRIMARY KEY AUTOINCREMENT,
    customer_id INTEGER NOT NULL REFERENCES customer(customer_id),
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    status TEXT NOT NULL CHECK (status IN ('AWAITING_PAYMENT', 'PAID', 'SHIPPED', 'COMPLETED', 'CANCELLED')),
    recipient_name TEXT NOT NULL,
    recipient_phone TEXT,
    delivery_address TEXT,
    delivery_method TEXT NOT NULL,
    delivery_cost_cents INTEGER NOT NULL CHECK (delivery_cost_cents >= 0),
    tracking_number TEXT,
    total_cents INTEGER NOT NULL CHECK (total_cents >= 0),
    CHECK (status <> 'SHIPPED' OR
        (delivery_method = 'Курьер' AND tracking_number IS NOT NULL AND length(trim(tracking_number)) > 0)),
    CHECK (status <> 'COMPLETED' OR delivery_method <> 'Курьер' OR
        (tracking_number IS NOT NULL AND length(trim(tracking_number)) > 0))
);

INSERT INTO store_order_v2 (
    order_id, customer_id, created_at, status, recipient_name, recipient_phone,
    delivery_address, delivery_method, delivery_cost_cents, tracking_number, total_cents
)
SELECT order_id, customer_id, created_at, status, recipient_name, recipient_phone,
       delivery_address, delivery_method, delivery_cost_cents, tracking_number, total_cents
FROM store_order;

INSERT INTO sqlite_sequence(name, seq)
SELECT 'store_order_v2', seq FROM sqlite_sequence
WHERE name = 'store_order'
  AND NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = 'store_order_v2');

UPDATE sqlite_sequence
SET seq = max(seq, coalesce((SELECT seq FROM sqlite_sequence WHERE name = 'store_order'), 0))
WHERE name = 'store_order_v2';

DROP TABLE store_order;
ALTER TABLE store_order_v2 RENAME TO store_order;
