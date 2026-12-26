package com.tomato.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when an authenticated user lacks the required role or does not own the
 * requested resource (for example: Restaurant A trying to edit Restaurant B's menu).
 * Maps to HTTP 403 Forbidden.
 */
public class ForbiddenException extends ApiException {

    public ForbiddenException(String message) {
        super(HttpStatus.FORBIDDEN, message);
    }
}

