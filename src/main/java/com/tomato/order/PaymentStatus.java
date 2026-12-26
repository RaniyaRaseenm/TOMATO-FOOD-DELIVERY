package com.tomato.order;

/**
 * Payment states stored on {@code orders.payment_status} (matches Flyway CHECK constraint).
 * Updated by M6 signed payment webhooks in a later phase.
 */
public enum PaymentStatus {
    PENDING,
    SUCCEEDED,
    FAILED,
    REFUNDED
}

