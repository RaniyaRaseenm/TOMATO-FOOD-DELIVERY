package com.tomato.auth.dto;

/**
 * Response body returned after successful registration or login.
 */
public record AuthResponse(
        String accessToken,
        String tokenType,
        long expiresInMs,
        UserSummaryResponse user
) {
}

