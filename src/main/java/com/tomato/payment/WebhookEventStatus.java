package com.tomato.payment;

/**
 * Processing outcomes stored on {@code webhook_events.status} (matches V1 CHECK constraint).
 */
public enum WebhookEventStatus {
    PROCESSED,
    REJECTED,
    FAILED
}

