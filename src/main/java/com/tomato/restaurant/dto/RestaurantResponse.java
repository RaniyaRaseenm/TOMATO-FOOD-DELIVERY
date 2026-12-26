package com.tomato.restaurant.dto;

import com.tomato.restaurant.Restaurant;

import java.time.Instant;
import java.util.UUID;

/**
 * Response DTO representing a restaurant.
 */
public record RestaurantResponse(
        UUID id,
        UUID ownerUserId,
        String name,
        String address,
        double latitude,
        double longitude,
        boolean open,
        Instant createdAt,
        Instant updatedAt
) {
    public static RestaurantResponse from(Restaurant restaurant) {
        return new RestaurantResponse(
                restaurant.getId(),
                restaurant.getOwnerUserId(),
                restaurant.getName(),
                restaurant.getAddress(),
                restaurant.getLatitude(),
                restaurant.getLongitude(),
                restaurant.isOpen(),
                restaurant.getCreatedAt(),
                restaurant.getUpdatedAt()
        );
    }
}

