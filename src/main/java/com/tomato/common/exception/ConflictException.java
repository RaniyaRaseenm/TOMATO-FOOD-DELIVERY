package com.tomato.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when an operation conflicts with current state (for example: illegal order
 * state transition, rider already took the offer, or idempotency key mismatch).
 * Maps to HTTP 409 Conflict.
 */
public class ConflictException extends ApiException {

    public ConflictException(String message) {
        super(HttpStatus.CONFLICT, message);
    }
}

