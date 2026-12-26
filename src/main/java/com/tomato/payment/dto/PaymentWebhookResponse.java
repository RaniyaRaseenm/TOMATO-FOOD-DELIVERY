package com.tomato.payment.dto;

import com.tomato.order.PaymentStatus;

import java.util.UUID;

/**
 * Safe acknowledgment response returned by {@code POST /api/payments/webhook}.
 */
public record PaymentWebhookResponse(
        String eventId,
        UUID orderId,
        String providerPaymentId,
        PaymentStatus paymentStatus,
        boolean duplicate,
        String message
) {
}

