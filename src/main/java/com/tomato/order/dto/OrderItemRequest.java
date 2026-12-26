package com.tomato.order.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/**
 * Single requested line item inside {@link CreateOrderRequest}.
 *
 * <p>Intentionally omits {@code price} or {@code total} — prices are always fetched from
 * PostgreSQL on the server so clients can never tamper with order totals.
 */
public record OrderItemRequest(
        @NotNull(message = "Menu item ID is required")
        UUID menuItemId,

        @Min(value = 1, message = "Quantity must be at least 1")
        int quantity
) {
}

