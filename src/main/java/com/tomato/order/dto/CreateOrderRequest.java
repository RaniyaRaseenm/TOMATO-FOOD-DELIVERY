package com.tomato.order.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * Request body for {@code POST /api/orders}.
 */
public record CreateOrderRequest(
        @NotNull(message = "Restaurant ID is required")
        UUID restaurantId,

        @NotEmpty(message = "Order must contain at least one menu item")
        @Valid
        List<OrderItemRequest> items,

        @Size(max = 1000, message = "Delivery address must not exceed 1000 characters")
        String deliveryAddress,

        @NotNull(message = "Delivery latitude is required")
        @DecimalMin(value = "-90.0", message = "Delivery latitude must be between -90 and 90")
        @DecimalMax(value = "90.0", message = "Delivery latitude must be between -90 and 90")
        Double deliveryLat,

        @NotNull(message = "Delivery longitude is required")
        @DecimalMin(value = "-180.0", message = "Delivery longitude must be between -180 and 180")
        @DecimalMax(value = "180.0", message = "Delivery longitude must be between -180 and 180")
        Double deliveryLng
) {
}

