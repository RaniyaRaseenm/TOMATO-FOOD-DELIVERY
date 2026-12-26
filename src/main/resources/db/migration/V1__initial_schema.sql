-- ============================================================================
-- TOMATO Food Delivery — V1 Initial Database Schema
-- Managed by Flyway. Every future schema change must go in a new V2__, V3__ file.
-- ============================================================================

-- 1. Users (M1: Authentication & RBAC)
CREATE TABLE users (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email         VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    full_name     VARCHAR(255) NOT NULL,
    role          VARCHAR(32)  NOT NULL CHECK (role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- 2. Restaurants (Catalog + pickup coordinates for distance/ETA)
CREATE TABLE restaurants (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id UUID             NOT NULL REFERENCES users (id),
    name          VARCHAR(255)     NOT NULL,
    address       TEXT,
    latitude      DOUBLE PRECISION NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    longitude     DOUBLE PRECISION NOT NULL CHECK (longitude BETWEEN -180 AND 180),
    is_open       BOOLEAN          NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ      NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ      NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_restaurants_owner ON restaurants (owner_user_id);

-- 3. Menu Items
CREATE TABLE menu_items (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    restaurant_id UUID           NOT NULL REFERENCES restaurants (id) ON DELETE CASCADE,
    name          VARCHAR(255)   NOT NULL,
    description   TEXT,
    price         NUMERIC(12, 2) NOT NULL CHECK (price >= 0),
    is_available  BOOLEAN        NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ    NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_menu_items_restaurant ON menu_items (restaurant_id);

-- 4. Riders (M3: Latest GPS snapshot & online status, M4: Carrying capacity)
CREATE TABLE riders (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID             NOT NULL UNIQUE REFERENCES users (id),
    is_online           BOOLEAN          NOT NULL DEFAULT FALSE,
    availability_status VARCHAR(32)      NOT NULL DEFAULT 'OFFLINE'
        CHECK (availability_status IN ('AVAILABLE', 'BUSY', 'OFFLINE')),
    active_order_count  INT              NOT NULL DEFAULT 0 CHECK (active_order_count >= 0),
    max_capacity        INT              NOT NULL DEFAULT 2 CHECK (max_capacity > 0),
    last_lat            DOUBLE PRECISION CHECK (last_lat IS NULL OR last_lat BETWEEN -90 AND 90),
    last_lng            DOUBLE PRECISION CHECK (last_lng IS NULL OR last_lng BETWEEN -180 AND 180),
    last_ping_at        TIMESTAMPTZ,
    version             BIGINT           NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ      NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ      NOT NULL DEFAULT NOW(),
    -- Hard DB-level safety net: a rider can never carry more orders than max_capacity
    CONSTRAINT chk_rider_capacity CHECK (active_order_count <= max_capacity)
);

-- 5. Orders (M2: State Machine, M4: Assigned Rider, M5: ETA, M6: Payment Gate)
CREATE TABLE orders (
    id                    UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    customer_id           UUID             NOT NULL REFERENCES users (id),
    restaurant_id         UUID             NOT NULL REFERENCES restaurants (id),
    assigned_rider_id     UUID REFERENCES riders (id),
    status                VARCHAR(32)      NOT NULL DEFAULT 'PLACED'
        CHECK (status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED', 'CANCELLED')),
    payment_status        VARCHAR(32)      NOT NULL DEFAULT 'PENDING'
        CHECK (payment_status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'REFUNDED')),
    delivery_address      TEXT,
    delivery_lat          DOUBLE PRECISION NOT NULL CHECK (delivery_lat BETWEEN -90 AND 90),
    delivery_lng          DOUBLE PRECISION NOT NULL CHECK (delivery_lng BETWEEN -180 AND 180),
    total_amount          NUMERIC(12, 2)   NOT NULL CHECK (total_amount >= 0),
    estimated_eta_minutes INT,
    estimated_delivery_at TIMESTAMPTZ,
    cancellation_reason   TEXT,
    cancelled_by_role     VARCHAR(32),
    version               BIGINT           NOT NULL DEFAULT 0,
    created_at            TIMESTAMPTZ      NOT NULL DEFAULT NOW(),
    updated_at            TIMESTAMPTZ      NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_orders_customer ON orders (customer_id, created_at DESC);
CREATE INDEX idx_orders_restaurant_status ON orders (restaurant_id, status);
CREATE INDEX idx_orders_rider_status ON orders (assigned_rider_id, status);
CREATE INDEX idx_orders_status ON orders (status);

-- 6. Order Items (stores price/name snapshots at order creation time)
CREATE TABLE order_items (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id            UUID           NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    menu_item_id        UUID REFERENCES menu_items (id),
    item_name_snapshot  VARCHAR(255)   NOT NULL,
    unit_price_snapshot NUMERIC(12, 2) NOT NULL CHECK (unit_price_snapshot >= 0),
    quantity            INT            NOT NULL CHECK (quantity > 0)
);

CREATE INDEX idx_order_items_order ON order_items (order_id);

-- 7. Order Status History (M2 audit trail & M7 "Why is my delivery late?")
CREATE TABLE order_status_history (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id           UUID        NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    from_status        VARCHAR(32),
    to_status          VARCHAR(32) NOT NULL,
    changed_by_user_id UUID REFERENCES users (id),
    changed_by_role    VARCHAR(32),
    reason             TEXT,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_order_status_history_order ON order_status_history (order_id, created_at ASC);

-- 8. Dispatch Offers (M4: 30s rider offers + concurrency guarantees)
CREATE TABLE dispatch_offers (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id     UUID             NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    rider_id     UUID             NOT NULL REFERENCES riders (id),
    distance_km  DOUBLE PRECISION NOT NULL CHECK (distance_km >= 0),
    status       VARCHAR(32)      NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'EXPIRED', 'CANCELLED')),
    offered_at   TIMESTAMPTZ      NOT NULL DEFAULT NOW(),
    expires_at   TIMESTAMPTZ      NOT NULL,
    responded_at TIMESTAMPTZ,
    version      BIGINT           NOT NULL DEFAULT 0
);

-- Hard DB-level safety net #1: at most ONE ACCEPTED offer per order
CREATE UNIQUE INDEX ux_dispatch_offers_one_accepted_per_order
    ON dispatch_offers (order_id)
    WHERE status = 'ACCEPTED';

-- Hard DB-level safety net #2: at most ONE active PENDING offer per (order, rider)
CREATE UNIQUE INDEX ux_dispatch_offers_order_rider_pending
    ON dispatch_offers (order_id, rider_id)
    WHERE status = 'PENDING';

-- Fast lookup for 30-second offer expiry scheduler
CREATE INDEX idx_dispatch_offers_pending_expiry
    ON dispatch_offers (expires_at)
    WHERE status = 'PENDING';

-- 9. Payments (M6: Verified payment records)
CREATE TABLE payments (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id            UUID           NOT NULL REFERENCES orders (id),
    provider_payment_id VARCHAR(255)   NOT NULL UNIQUE,
    amount              NUMERIC(12, 2) NOT NULL CHECK (amount >= 0),
    currency            VARCHAR(10)    NOT NULL DEFAULT 'INR',
    status              VARCHAR(32)    NOT NULL
        CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'REFUNDED')),
    paid_at             TIMESTAMPTZ,
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_payments_order ON payments (order_id);

-- 10. Webhook Events (M6: Replay protection & duplicate event detection)
CREATE TABLE webhook_events (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id          VARCHAR(255) NOT NULL UNIQUE,
    event_type        VARCHAR(100) NOT NULL,
    payload_timestamp TIMESTAMPTZ  NOT NULL,
    signature_valid   BOOLEAN      NOT NULL,
    status            VARCHAR(32)  NOT NULL CHECK (status IN ('PROCESSED', 'REJECTED', 'FAILED')),
    processed_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- 11. Idempotency Keys (M2: Safe retries for order creation/transitions)
CREATE TABLE idempotency_keys (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    idempotency_key VARCHAR(255) NOT NULL UNIQUE,
    user_id         UUID         NOT NULL REFERENCES users (id),
    endpoint        VARCHAR(255) NOT NULL,
    request_hash    VARCHAR(64)  NOT NULL,
    response_status INT          NOT NULL,
    response_body   JSONB,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    expires_at      TIMESTAMPTZ  NOT NULL
);

CREATE INDEX idx_idempotency_keys_expires_at ON idempotency_keys (expires_at);

