package com.tomato.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when a client sends logically invalid request data.
 * Maps to HTTP 400 Bad Request.
 */
public class BadRequestException extends ApiException {

    public BadRequestException(String message) {
        super(HttpStatus.BAD_REQUEST, message);
    }
}

