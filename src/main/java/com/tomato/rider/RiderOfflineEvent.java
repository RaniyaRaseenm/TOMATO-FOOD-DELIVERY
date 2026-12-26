package com.tomato.rider;

import java.time.Instant;
import java.util.UUID;

/**
 * Internal Spring event published when a rider transitions offline (manually or via 60s silence).
 * Consumed after commit by M5 tracking to emit {@code tracking-unavailable}.
 */
public record RiderOfflineEvent(
        UUID riderId,
        Instant offlineAt
) {
}

