package com.tomato.rider.dto;

import com.tomato.rider.Rider;
import com.tomato.rider.RiderAvailabilityStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Response representation of a rider's profile, capacity, availability, and latest location snapshot.
 */
public record RiderProfileResponse(
        UUID riderId,
        UUID userId,
        boolean online,
        RiderAvailabilityStatus availabilityStatus,
        int activeOrderCount,
        int maxCapacity,
        boolean hasAvailableCapacity,
        Double lastLatitude,
        Double lastLongitude,
        Instant lastPingAt,
        Boolean heartbeatAlive
) {
    public static RiderProfileResponse from(Rider rider, Boolean heartbeatAlive) {
        return new RiderProfileResponse(
                rider.getId(),
                rider.getUserId(),
                rider.isOnline(),
                rider.getAvailabilityStatus(),
                rider.getActiveOrderCount(),
                rider.getMaxCapacity(),
                rider.hasAvailableCapacity(),
                rider.getLastLat(),
                rider.getLastLng(),
                rider.getLastPingAt(),
                heartbeatAlive
        );
    }
}

