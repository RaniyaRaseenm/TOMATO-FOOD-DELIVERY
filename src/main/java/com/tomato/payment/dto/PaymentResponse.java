package com.tomato.payment.dto;

import com.tomato.order.PaymentStatus;
import com.tomato.payment.Payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Safe read response returned by {@code GET /api/orders/{orderId}/payment}.
 * Never exposes provider secrets, raw signatures, or card details.
 */
public record PaymentResponse(
        UUID orderId,
        PaymentStatus orderPaymentStatus,
        List<PaymentRecordDto> payments
) {
    public record PaymentRecordDto(
            UUID id,
            String providerPaymentId,
            BigDecimal amount,
            String currency,
            PaymentStatus status,
            Instant paidAt,
            Instant createdAt
    ) {
        public static PaymentRecordDto from(Payment payment) {
            return new PaymentRecordDto(
                    payment.getId(),
                    payment.getProviderPaymentId(),
                    payment.getAmount(),
                    payment.getCurrency(),
                    payment.getStatus(),
                    payment.getPaidAt(),
                    payment.getCreatedAt()
            );
        }
    }
}

