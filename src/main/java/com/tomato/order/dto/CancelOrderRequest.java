package com.tomato.order.dto;

import jakarta.validation.constraints.Size;

/**
 * Optional request body for {@code PATCH /api/orders/{id}/cancel}.
 */
public record CancelOrderRequest(
        @Size(max = 500, message = "Cancellation reason must not exceed 500 characters")
        String reason
) {
}

