PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS category (
    category_id INTEGER PRIMARY KEY,
    name TEXT NOT NULL UNIQUE
);

CREATE TABLE IF NOT EXISTS franchise (
    franchise_id INTEGER PRIMARY KEY,
    name TEXT NOT NULL UNIQUE
);

CREATE TABLE IF NOT EXISTS product (
    product_id INTEGER PRIMARY KEY,
    sku TEXT NOT NULL UNIQUE,
    name TEXT NOT NULL,
    search_text TEXT NOT NULL,
    category_id INTEGER NOT NULL REFERENCES category(category_id),
    franchise_id INTEGER REFERENCES franchise(franchise_id),
    unit_price_cents INTEGER NOT NULL CHECK (unit_price_cents >= 0),
    stock_qty INTEGER NOT NULL CHECK (stock_qty >= 0),
    reserved_qty INTEGER NOT NULL DEFAULT 0
        CHECK (reserved_qty >= 0 AND reserved_qty <= stock_qty),
    active INTEGER NOT NULL DEFAULT 1 CHECK (active IN (0, 1))
);

CREATE INDEX IF NOT EXISTS idx_product_category ON product(category_id);
CREATE INDEX IF NOT EXISTS idx_product_franchise ON product(franchise_id);

CREATE TABLE IF NOT EXISTS customer (
    customer_id INTEGER PRIMARY KEY,
    full_name TEXT NOT NULL,
    phone TEXT,
    email TEXT
);

CREATE TABLE IF NOT EXISTS store_order (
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

CREATE INDEX IF NOT EXISTS idx_order_customer ON store_order(customer_id);
CREATE INDEX IF NOT EXISTS idx_order_status ON store_order(status);

CREATE TABLE IF NOT EXISTS order_item (
    order_id INTEGER NOT NULL REFERENCES store_order(order_id) ON DELETE CASCADE,
    product_id INTEGER NOT NULL REFERENCES product(product_id),
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    unit_price_cents INTEGER NOT NULL CHECK (unit_price_cents >= 0),
    PRIMARY KEY (order_id, product_id)
);

CREATE TABLE IF NOT EXISTS payment (
    payment_id INTEGER PRIMARY KEY AUTOINCREMENT,
    order_id INTEGER NOT NULL REFERENCES store_order(order_id),
    method TEXT NOT NULL,
    amount_cents INTEGER NOT NULL CHECK (amount_cents >= 0),
    status TEXT NOT NULL CHECK (status IN ('ACCEPTED', 'REJECTED')),
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_payment_order ON payment(order_id);
