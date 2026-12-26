package com.tomato.rider.dto;

import com.tomato.rider.RiderAvailabilityStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Admin/dispatch view of a nearby rider returned by {@code GET /api/riders/nearby}.
 */
public record NearbyRiderResponse(
        UUID riderId,
        UUID userId,
        double latitude,
        double longitude,
        double distanceKm,
        boolean online,
        RiderAvailabilityStatus availabilityStatus,
        int activeOrderCount,
        int maxCapacity,
        boolean hasAvailableCapacity,
        Instant lastPingAt,
        boolean heartbeatAlive
) {
}

