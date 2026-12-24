package com.moneylens.backend.smartsnap.scan;

import org.springframework.http.HttpStatus;

public final class SmartSnapScanTransactionException extends RuntimeException {
    private final HttpStatus status;
    private final String errorCode;

    public SmartSnapScanTransactionException(HttpStatus status, String errorCode, String message) {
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
