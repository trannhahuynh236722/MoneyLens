package com.moneylens.backend.smartsnap.credit;

import org.springframework.http.HttpStatus;

public final class SmartSnapCreditException extends RuntimeException {
    private final HttpStatus status;
    private final String errorCode;

    public SmartSnapCreditException(HttpStatus status, String errorCode, String message) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
    }

    public HttpStatus status() {
        return status;
    }

    public String errorCode() {
        return errorCode;
    }
}
