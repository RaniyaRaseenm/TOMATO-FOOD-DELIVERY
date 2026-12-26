-- ============================================================================
-- TOMATO Food Delivery — V4 Payment Uniqueness Guard (M6)
-- Preserves V1, V2, and V3 intact.
-- Enforces at most ONE SUCCEEDED payment per order at the database level,
-- complementing V1's UNIQUE (provider_payment_id) and webhook_events.event_id.
-- ============================================================================

CREATE UNIQUE INDEX ux_payments_one_succeeded_per_order
    ON payments (order_id)
    WHERE status = 'SUCCEEDED';

