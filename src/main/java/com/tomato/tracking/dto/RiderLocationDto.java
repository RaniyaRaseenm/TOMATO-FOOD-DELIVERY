package com.tomato.tracking.dto;

/**
 * Geographic coordinate pair exposed in tracking responses.
 */
public record RiderLocationDto(
        double latitude,
        double longitude
) {
}

