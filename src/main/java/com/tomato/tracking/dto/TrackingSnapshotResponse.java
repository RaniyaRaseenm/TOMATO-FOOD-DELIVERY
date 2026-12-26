package com.tomato.tracking.dto;

import com.tomato.order.OrderStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Tracking snapshot returned by {@code GET /api/orders/{orderId}/track} and streamed over
 * {@code GET /api/orders/{orderId}/track/stream}.
 *
 * <p>Never exposes passwords, tokens, raw entities, customer contact details, or unnecessary
 * rider personal details. Unknown coordinates and ETAs remain {@code null} (never fabricated).
 */
public record TrackingSnapshotResponse(
        UUID orderId,
        OrderStatus orderStatus,
        boolean riderAssigned,
        RiderLocationDto riderLocation,
        Instant locationUpdatedAt,
        Boolean riderOnline,
        Integer estimatedArrivalMinutes,
        Instant estimatedArrivalAt,
        boolean trackingAvailable,
        Instant lastUpdatedAt,
        String message
) {
}

