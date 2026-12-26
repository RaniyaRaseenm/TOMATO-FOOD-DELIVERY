package com.tomato.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Base class for business/domain exceptions that map cleanly to an HTTP status code.
 *
 * <p>Instead of repeating try/catch blocks in every controller, services throw subclasses
 * of {@code ApiException} (like {@link ResourceNotFoundException} or {@link ConflictException}),
 * and {@link GlobalExceptionHandler} converts them into a standard JSON error response.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
