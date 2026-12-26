package com.tomato.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when a required backing dependency (such as Redis GEO) is temporarily unavailable.
 * Maps to HTTP 503 Service Unavailable.
 */
public class ServiceUnavailableException extends ApiException {

    public ServiceUnavailableException(String message) {
        super(HttpStatus.SERVICE_UNAVAILABLE, message);
    }
}

