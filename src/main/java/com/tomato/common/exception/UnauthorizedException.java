package com.tomato.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when authentication fails (missing/invalid/expired JWT or wrong password).
 * Maps to HTTP 401 Unauthorized.
 */
public class UnauthorizedException extends ApiException {

    public UnauthorizedException(String message) {
        super(HttpStatus.UNAUTHORIZED, message);
    }
}

