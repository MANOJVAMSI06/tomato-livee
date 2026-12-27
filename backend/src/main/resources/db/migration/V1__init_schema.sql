-- Tomato Live initial PostgreSQL schema
-- Concurrency invariants enforced via constraints, partial unique indexes, and row-level locks.

CREATE TABLE users (
    id VARCHAR(36) PRIMARY KEY,
    email VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(200) NOT NULL,
    role VARCHAR(32) NOT NULL CHECK (role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')),
    phone VARCHAR(40),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE restaurants (
    id VARCHAR(36) PRIMARY KEY,
    owner_user_id VARCHAR(36) NOT NULL UNIQUE REFERENCES users(id),
    name VARCHAR(200) NOT NULL,
    cuisine VARCHAR(120) NOT NULL,
    description TEXT,
    image_url VARCHAR(500),
    rating NUMERIC(3, 2) NOT NULL DEFAULT 4.50,
    avg_prep_minutes INT NOT NULL DEFAULT 18,
    delivery_fee NUMERIC(10, 2) NOT NULL DEFAULT 29.00,
    address VARCHAR(400),
    lat DOUBLE PRECISION NOT NULL,
    lng DOUBLE PRECISION NOT NULL,
    is_open BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE menu_items (
    id VARCHAR(36) PRIMARY KEY,
    restaurant_id VARCHAR(36) NOT NULL REFERENCES restaurants(id) ON DELETE CASCADE,
    name VARCHAR(200) NOT NULL,
    description TEXT,
    category VARCHAR(100) NOT NULL,
    price NUMERIC(10, 2) NOT NULL CHECK (price > 0),
    image_url VARCHAR(500),
    is_veg BOOLEAN NOT NULL DEFAULT FALSE,
    is_available BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_menu_items_restaurant ON menu_items(restaurant_id);

CREATE TABLE riders (
    id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(36) NOT NULL UNIQUE REFERENCES users(id),
    name VARCHAR(200) NOT NULL,
    vehicle_type VARCHAR(50) NOT NULL DEFAULT 'BIKE',
    capacity INT NOT NULL DEFAULT 2 CHECK (capacity > 0 AND capacity <= 10),
    active_orders INT NOT NULL DEFAULT 0 CHECK (active_orders >= 0 AND active_orders <= capacity),
    is_online BOOLEAN NOT NULL DEFAULT FALSE,
    last_lat DOUBLE PRECISION,
    last_lng DOUBLE PRECISION,
    last_seen_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_riders_online_capacity ON riders(is_online, active_orders, capacity);

CREATE TABLE orders (
    id VARCHAR(36) PRIMARY KEY,
    customer_id VARCHAR(36) NOT NULL REFERENCES users(id),
    restaurant_id VARCHAR(36) NOT NULL REFERENCES restaurants(id),
    rider_id VARCHAR(36) REFERENCES riders(id),
    status VARCHAR(32) NOT NULL CHECK (status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED', 'CANCELLED')),
    payment_status VARCHAR(32) NOT NULL DEFAULT 'PENDING' CHECK (payment_status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'REFUNDED')),
    total NUMERIC(12, 2) NOT NULL CHECK (total > 0),
    delivery_address VARCHAR(500),
    delivery_lat DOUBLE PRECISION NOT NULL,
    delivery_lng DOUBLE PRECISION NOT NULL,
    surge_multiplier NUMERIC(4, 2) NOT NULL DEFAULT 1.00,
    is_batched BOOLEAN NOT NULL DEFAULT FALSE,
    delay_reason VARCHAR(64),
    cancellation_reason VARCHAR(300),
    placed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    accepted_at TIMESTAMPTZ,
    ready_at TIMESTAMPTZ,
    assigned_at TIMESTAMPTZ,
    picked_up_at TIMESTAMPTZ,
    delivered_at TIMESTAMPTZ,
    cancelled_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_orders_customer ON orders(customer_id, placed_at DESC);
CREATE INDEX idx_orders_restaurant ON orders(restaurant_id, status, placed_at DESC);
CREATE INDEX idx_orders_rider ON orders(rider_id, status);
CREATE INDEX idx_orders_status_ready ON orders(status, ready_at) WHERE status = 'READY';

CREATE TABLE order_items (
    id VARCHAR(36) PRIMARY KEY,
    order_id VARCHAR(36) NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    menu_item_id VARCHAR(36),
    name VARCHAR(200) NOT NULL,
    quantity INT NOT NULL CHECK (quantity > 0),
    unit_price NUMERIC(10, 2) NOT NULL CHECK (unit_price > 0)
);

CREATE INDEX idx_order_items_order ON order_items(order_id);

CREATE TABLE order_status_history (
    id VARCHAR(36) PRIMARY KEY,
    order_id VARCHAR(36) NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    from_status VARCHAR(32),
    to_status VARCHAR(32) NOT NULL,
    actor_user_id VARCHAR(36),
    actor_role VARCHAR(32),
    note VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_order_history_order ON order_status_history(order_id, created_at ASC);

CREATE TABLE idempotency_keys (
    id VARCHAR(36) PRIMARY KEY,
    customer_id VARCHAR(36) NOT NULL REFERENCES users(id),
    idempotency_key VARCHAR(255) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    order_id VARCHAR(36) NOT NULL REFERENCES orders(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_customer_idempotency_key UNIQUE (customer_id, idempotency_key)
);

CREATE TABLE dispatch_jobs (
    id VARCHAR(36) PRIMARY KEY,
    order_id VARCHAR(36) NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    status VARCHAR(32) NOT NULL CHECK (status IN ('PENDING', 'PROCESSING', 'RETRY', 'COMPLETED', 'CANCELLED', 'EXHAUSTED')),
    attempts INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 12,
    next_run_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    locked_at TIMESTAMPTZ,
    locked_by VARCHAR(100),
    last_error VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_dispatch_jobs_poll ON dispatch_jobs(status, next_run_at);
CREATE UNIQUE INDEX uq_active_dispatch_job_per_order ON dispatch_jobs(order_id) WHERE status IN ('PENDING', 'PROCESSING', 'RETRY');

CREATE TABLE dispatch_offers (
    id VARCHAR(36) PRIMARY KEY,
    order_id VARCHAR(36) NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    rider_id VARCHAR(36) NOT NULL REFERENCES riders(id),
    status VARCHAR(32) NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'EXPIRED', 'REJECTED', 'CANCELLED', 'SUPERSEDED')),
    distance_km DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    score DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    is_batched BOOLEAN NOT NULL DEFAULT FALSE,
    surge_multiplier NUMERIC(4, 2) NOT NULL DEFAULT 1.00,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    responded_at TIMESTAMPTZ
);

CREATE INDEX idx_dispatch_offers_rider ON dispatch_offers(rider_id, status, expires_at);
CREATE INDEX idx_dispatch_offers_order ON dispatch_offers(order_id, status);
CREATE INDEX idx_dispatch_offers_expiry ON dispatch_offers(status, expires_at) WHERE status = 'PENDING';
-- Database-level safety net: at most ONE pending offer and ONE accepted offer per order.
CREATE UNIQUE INDEX uq_pending_offer_per_order ON dispatch_offers(order_id) WHERE status = 'PENDING';
CREATE UNIQUE INDEX uq_accepted_offer_per_order ON dispatch_offers(order_id) WHERE status = 'ACCEPTED';

CREATE TABLE payment_events (
    id VARCHAR(36) PRIMARY KEY,
    event_id VARCHAR(255) NOT NULL UNIQUE,
    order_id VARCHAR(36) NOT NULL REFERENCES orders(id),
    event_type VARCHAR(100) NOT NULL,
    amount NUMERIC(12, 2) NOT NULL,
    status VARCHAR(32) NOT NULL CHECK (status IN ('PROCESSED', 'REJECTED', 'IGNORED')),
    signature_header VARCHAR(500),
    raw_payload TEXT NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_payment_events_order ON payment_events(order_id, received_at DESC);

CREATE TABLE operational_events (
    id VARCHAR(36) PRIMARY KEY,
    event_type VARCHAR(80) NOT NULL,
    order_id VARCHAR(36),
    rider_id VARCHAR(36),
    severity VARCHAR(20) NOT NULL DEFAULT 'INFO',
    message VARCHAR(600) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_operational_events_created ON operational_events(created_at DESC);
