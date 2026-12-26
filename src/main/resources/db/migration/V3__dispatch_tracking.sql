-- ============================================================================
-- TOMATO Food Delivery — V3 Automatic Dispatch Tracking (M4)
-- Preserves V1 and V2 intact. Adds durable dispatch_jobs for restart-safe
-- retry/backoff tracking and enforces at most ONE PENDING offer per order.
-- ============================================================================

CREATE TABLE dispatch_jobs (
    id                UUID             PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id          UUID             NOT NULL UNIQUE REFERENCES orders (id) ON DELETE CASCADE,
    status            VARCHAR(32)      NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'OFFERED', 'ASSIGNED', 'WAITING_FOR_RIDER', 'CANCELLED', 'FAILED')),
    attempt_count     INT              NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    current_radius_km DOUBLE PRECISION NOT NULL DEFAULT 5.0 CHECK (current_radius_km > 0),
    last_error        TEXT,
    next_attempt_at   TIMESTAMPTZ      NOT NULL DEFAULT NOW(),
    created_at        TIMESTAMPTZ      NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ      NOT NULL DEFAULT NOW(),
    version           BIGINT           NOT NULL DEFAULT 0
);

CREATE INDEX idx_dispatch_jobs_due
    ON dispatch_jobs (next_attempt_at)
    WHERE status IN ('PENDING', 'WAITING_FOR_RIDER');

-- Hard DB-level safety net #3: at most ONE active PENDING offer per order
CREATE UNIQUE INDEX ux_dispatch_offers_one_pending_per_order
    ON dispatch_offers (order_id)
    WHERE status = 'PENDING';

CREATE INDEX idx_dispatch_offers_rider_status
    ON dispatch_offers (rider_id, status, expires_at);

CREATE INDEX idx_dispatch_offers_order_offered
    ON dispatch_offers (order_id, offered_at ASC);

