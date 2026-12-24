package com.moneylens.backend.smartsnap.hybrid;

import org.springframework.http.HttpStatus;

public class SmartSnapHybridException extends RuntimeException {
    private final HttpStatus status;
    private final String errorCode;
    private final Integer retryAfterSeconds;

    public SmartSnapHybridException(HttpStatus status, String errorCode, String message) {
        this(status, errorCode, message, null);
    }

    public SmartSnapHybridException(
            HttpStatus status,
            String errorCode,
            String message,
            Integer retryAfterSeconds
    ) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public HttpStatus status() {
        return status;
    }

    public String errorCode() {
        return errorCode;
    }

    public Integer retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
