package com.tomato.payment.dto;

/**
 * Non-sensitive feature flag response returned by {@code GET /api/payments/demo-status}.
 */
public record DemoPaymentStatusResponse(boolean demoPaymentsEnabled) {
}
