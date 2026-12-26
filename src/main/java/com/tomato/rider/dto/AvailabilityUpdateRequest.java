package com.tomato.rider.dto;

import jakarta.validation.constraints.NotNull;

/**
 * Request payload for {@code PATCH /api/riders/availability}.
 */
public record AvailabilityUpdateRequest(
        @NotNull(message = "online is required")
        Boolean online
) {
}

