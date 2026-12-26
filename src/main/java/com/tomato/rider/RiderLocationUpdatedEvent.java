package com.tomato.rider;

import java.time.Instant;
import java.util.UUID;

/**
 * Internal Spring event published when a rider records a validated GPS ping.
 * Consumed after commit by M5 tracking to push live coordinates and ETA updates.
 */
public record RiderLocationUpdatedEvent(
        UUID riderId,
        double latitude,
        double longitude,
        Instant updatedAt
) {
}

