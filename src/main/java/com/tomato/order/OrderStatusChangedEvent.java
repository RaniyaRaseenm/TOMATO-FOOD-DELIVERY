package com.tomato.order;

import com.tomato.auth.UserRole;

import java.time.Instant;
import java.util.UUID;

/**
 * Lightweight internal Spring event published after every order status change.
 *
 * <p>Provides a clean integration seam for future modules without coupling M2 to them:
 * <ul>
 *   <li>M4 (Dispatch) can listen for transitions to {@link OrderStatus#READY}.</li>
 *   <li>M5 (Live Tracking) can broadcast updates over SSE/Redis Pub/Sub.</li>
 * </ul>
 */
public record OrderStatusChangedEvent(
        UUID orderId,
        UUID restaurantId,
        UUID customerId,
        UUID assignedRiderId,
        OrderStatus fromStatus,
        OrderStatus toStatus,
        UUID changedByUserId,
        UserRole changedByRole,
        String reason,
        Instant occurredAt
) {
}

