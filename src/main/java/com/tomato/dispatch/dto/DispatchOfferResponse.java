package com.tomato.dispatch.dto;

import com.tomato.dispatch.DispatchOffer;
import com.tomato.dispatch.DispatchOfferStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Response representation of a dispatch offer.
 * Intentionally excludes private customer details.
 */
public record DispatchOfferResponse(
        UUID offerId,
        UUID orderId,
        UUID riderId,
        UUID restaurantId,
        String restaurantName,
        double distanceKm,
        DispatchOfferStatus status,
        Instant offeredAt,
        Instant expiresAt,
        Instant respondedAt
) {
    public static DispatchOfferResponse from(
            DispatchOffer offer,
            UUID restaurantId,
            String restaurantName) {
        return new DispatchOfferResponse(
                offer.getId(),
                offer.getOrderId(),
                offer.getRiderId(),
                restaurantId,
                restaurantName,
                offer.getDistanceKm(),
                offer.getStatus(),
                offer.getOfferedAt(),
                offer.getExpiresAt(),
                offer.getRespondedAt()
        );
    }
}

