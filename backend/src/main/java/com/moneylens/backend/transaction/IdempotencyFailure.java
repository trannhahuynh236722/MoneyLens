package com.moneylens.backend.transaction;

final class IdempotencyFailure extends RuntimeException {
    final int status;
    final String code;
    IdempotencyFailure(int status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }
}
