package com.tomato.common.health;

import java.time.Instant;
import java.util.Map;

/**
 * Simple, beginner-friendly health-check response showing the overall status
 * of the TOMATO backend and live connectivity to PostgreSQL and Redis.
 */
public record HealthResponse(
        String service,
        String status,
        Instant timestamp,
        Map<String, String> dependencies
) {
}

