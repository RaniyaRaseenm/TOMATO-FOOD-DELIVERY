package com.tomato.common.exception;

import java.time.Instant;
import java.util.Map;

/**
 * Consistent JSON error body returned by {@link GlobalExceptionHandler} for every API failure.
 *
 * <p>Using one standard error format makes frontend integration, debugging, and testing
 * much simpler than returning random shapes from different controllers.
 */
public record ApiErrorResponse(
        Instant timestamp,
        int status,
        String error,
        String message,
        String path,
        Map<String, String> fieldErrors
) {
}

