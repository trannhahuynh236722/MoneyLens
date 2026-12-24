package com.moneylens.backend.transaction;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice(assignableTypes = TransactionController.class)
class IdempotencyAdvice {
    @ExceptionHandler(IdempotencyFailure.class)
    ResponseEntity<Map<String, String>> handle(IdempotencyFailure ex) {
        return ResponseEntity.status(ex.status).header("Cache-Control", "no-store")
                .body(Map.of("code", ex.code));
    }
}
