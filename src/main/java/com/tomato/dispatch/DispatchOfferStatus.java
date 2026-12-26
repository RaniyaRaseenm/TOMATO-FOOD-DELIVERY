package com.tomato.dispatch;

/**
 * Lifecycle states of a rider dispatch offer (matches {@code dispatch_offers.status} CHECK constraint).
 */
public enum DispatchOfferStatus {
    PENDING,
    ACCEPTED,
    REJECTED,
    EXPIRED,
    CANCELLED
}

