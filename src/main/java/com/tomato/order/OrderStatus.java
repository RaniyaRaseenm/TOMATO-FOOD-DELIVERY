package com.tomato.order;

/**
 * Lifecycle states of a food delivery order (matches Flyway CHECK constraint on {@code orders.status}).
 */
public enum OrderStatus {
    PLACED,
    ACCEPTED,
    READY,
    PICKED_UP,
    DELIVERED,
    CANCELLED
}

