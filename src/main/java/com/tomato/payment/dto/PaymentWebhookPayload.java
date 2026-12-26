package com.tomato.payment.dto;

import com.tomato.order.PaymentStatus;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Verified incoming webhook payload parsed only AFTER HMAC-SHA256 signature and timestamp checks pass.
 *
 * <p>Never accepts or persists raw card details (PAN, CVV, expiry).
 */
public record PaymentWebhookPayload(
        String eventId,
        String eventType,
        String providerPaymentId,
        UUID orderId,
        BigDecimal amount,
        String currency,
        PaymentStatus status
) {
}

