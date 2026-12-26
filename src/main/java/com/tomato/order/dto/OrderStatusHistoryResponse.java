package com.tomato.order.dto;

import com.tomato.order.OrderStatus;
import com.tomato.order.OrderStatusHistory;

import java.time.Instant;
import java.util.UUID;

/**
 * Response representation of a single {@code order_status_history} audit entry.
 */
public record OrderStatusHistoryResponse(
        UUID id,
        OrderStatus fromStatus,
        OrderStatus toStatus,
        UUID changedByUserId,
        String changedByRole,
        String reason,
        Instant createdAt
) {
    public static OrderStatusHistoryResponse from(OrderStatusHistory history) {
        return new OrderStatusHistoryResponse(
                history.getId(),
                history.getFromStatus(),
                history.getToStatus(),
                history.getChangedByUserId(),
                history.getChangedByRole(),
                history.getReason(),
                history.getCreatedAt()
        );
    }
}

