package com.tomato.order.dto;

import com.tomato.order.Order;
import com.tomato.order.OrderStatus;
import com.tomato.order.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Full order response including line item snapshots and status transition history.
 */
public record OrderResponse(
        UUID id,
        UUID customerId,
        UUID restaurantId,
        UUID assignedRiderId,
        OrderStatus status,
        PaymentStatus paymentStatus,
        String deliveryAddress,
        double deliveryLat,
        double deliveryLng,
        BigDecimal totalAmount,
        Integer estimatedEtaMinutes,
        Instant estimatedDeliveryAt,
        String cancellationReason,
        String cancelledByRole,
        long version,
        Instant createdAt,
        Instant updatedAt,
        List<OrderItemResponse> items,
        List<OrderStatusHistoryResponse> statusHistory
) {
    public static OrderResponse from(
            Order order,
            List<OrderItemResponse> items,
            List<OrderStatusHistoryResponse> statusHistory) {
        return new OrderResponse(
                order.getId(),
                order.getCustomerId(),
                order.getRestaurantId(),
                order.getAssignedRiderId(),
                order.getStatus(),
                order.getPaymentStatus(),
                order.getDeliveryAddress(),
                order.getDeliveryLat(),
                order.getDeliveryLng(),
                order.getTotalAmount(),
                order.getEstimatedEtaMinutes(),
                order.getEstimatedDeliveryAt(),
                order.getCancellationReason(),
                order.getCancelledByRole(),
                order.getVersion(),
                order.getCreatedAt(),
                order.getUpdatedAt(),
                items,
                statusHistory
        );
    }
}

