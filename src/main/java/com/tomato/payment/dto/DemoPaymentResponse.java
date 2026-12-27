package com.tomato.payment.dto;

import com.tomato.order.PaymentStatus;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Response returned by {@code POST /api/orders/{orderId}/payment/demo}.
 * Always explicitly marks {@code demoPayment = true} so simulated payments are never
 * mistaken for real transactions.
 */
public record DemoPaymentResponse(
        UUID orderId,
        UUID paymentId,
        String providerPaymentId,
        BigDecimal amount,
        String currency,
        PaymentStatus paymentStatus,
        boolean demoPayment,
        boolean duplicate,
        String message
) {
}
