package com.tomato.tracking.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Envelope published over Redis Pub/Sub and delivered as Server-Sent Events.
 */
public record TrackingEventPayload(
        String eventId,
        String eventType,
        UUID orderId,
        TrackingSnapshotResponse snapshot,
        Instant emittedAt
) {
}

