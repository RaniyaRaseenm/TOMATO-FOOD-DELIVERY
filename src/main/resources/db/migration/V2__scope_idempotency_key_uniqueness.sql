-- ============================================================================
-- TOMATO Food Delivery — V2 Scope Idempotency Key Uniqueness
-- Preserves V1 intact. Changes idempotency_key uniqueness from global to
-- (user_id, endpoint, idempotency_key) so different users can safely use the
-- same key string without colliding or leaking cached responses.
-- ============================================================================

ALTER TABLE idempotency_keys
    DROP CONSTRAINT IF EXISTS idempotency_keys_idempotency_key_key;

ALTER TABLE idempotency_keys
    ADD CONSTRAINT uq_idempotency_keys_user_endpoint_key
        UNIQUE (user_id, endpoint, idempotency_key);

