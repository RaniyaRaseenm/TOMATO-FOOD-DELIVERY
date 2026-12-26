package com.tomato.dispatch.dto;

import com.tomato.order.OrderStatus;

import java.util.List;
import java.util.UUID;

/**
 * Audit view returned by {@code GET /api/orders/{id}/dispatch-offers} for the owning
 * {@code RESTAURANT} or {@code ADMIN}.
 */
public record OrderDispatchSummaryResponse(
        UUID orderId,
        OrderStatus orderStatus,
        UUID assignedRiderId,
        DispatchJobResponse dispatchJob,
        List<DispatchOfferResponse> offers
) {
}

