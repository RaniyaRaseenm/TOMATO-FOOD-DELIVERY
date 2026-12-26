package com.tomato.support.dto;

import com.tomato.dispatch.DispatchJobStatus;
import com.tomato.order.OrderStatus;
import com.tomato.order.PaymentStatus;
import com.tomato.tracking.dto.RiderLocationDto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Privacy-safe, verified backend facts used to answer customer support questions.
 *
 * <p>Never exposes passwords, JWTs, webhook secrets, card details, signatures, emails,
 * or internal user UUIDs ({@code customerId}, {@code ownerUserId}, {@code changedByUserId}).
 */
public record SupportFactsResponse(
        UUID orderId,
        String restaurantName,
        OrderStatus orderStatus,
        PaymentStatus paymentStatus,
        BigDecimal orderTotal,
        Instant orderCreatedAt,
        boolean riderAssigned,
        RiderLocationDto riderLocation,
        Boolean riderOnline,
        boolean trackingAvailable,
        Integer estimatedArrivalMinutes,
        Instant estimatedArrivalAt,
        String trackingMessage,
        DispatchJobStatus dispatchStatus,
        int dispatchAttempts,
        int pendingOfferCount,
        int rejectedOfferCount,
        int expiredOfferCount,
        String cancellationReason,
        String cancelledByRole,
        List<String> delayReasons,
        List<TransitionFact> recentTransitions,
        Instant lastUpdatedAt
) {
    public record TransitionFact(
            OrderStatus fromStatus,
            OrderStatus toStatus,
            String changedByRole,
            String reason,
            Instant occurredAt
    ) {
    }
}

