package com.tomato.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Strongly typed configuration holder for all custom {@code tomato.*} settings
 * defined in {@code application.yml} and environment variables.
 *
 * <p>Keeping all tunable numbers (like max rider capacity or webhook replay window)
 * here prevents magic numbers scattered across the codebase.
 */
@ConfigurationProperties(prefix = "tomato")
public record TomatoProperties(
        Jwt jwt,
        Rider rider,
        Dispatch dispatch,
        Payment payment,
        Ai ai
) {
    public record Jwt(String secret, long expirationMs) {}

    public record Rider(int maxCapacityDefault, int offlineThresholdSeconds) {}

    public record Dispatch(int offerTimeoutSeconds) {}

    public record Payment(String webhookSecret, int webhookMaxAgeSeconds) {}

    public record Ai(String providerType, String apiKey, String baseUrl, String model) {}
}

