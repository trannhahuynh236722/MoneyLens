package com.moneylens.backend.wallet;

import com.moneylens.backend.wallet.balance.WalletBalanceController;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Sanitized error responses for wallet endpoints; never leaks SQL, causes, or rejected input. */
@RestControllerAdvice(assignableTypes = {WalletController.class, WalletBalanceController.class})
public class WalletExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Set<String> SAFE_ROUTE_PATTERNS = Set.of(
            "/api/v1/finance/wallets",
            "/api/v1/finance/wallets/{walletId}",
            "/api/v1/finance/wallets/{walletId}/archive",
            "/api/v1/finance/wallets/{walletId}/default",
            "/api/v1/finance/wallets/balances",
            "/api/v1/finance/wallets/{walletId}/balance"
    );

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception,
            Object body,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        String message = status.is4xxClientError() ? "Invalid wallet request" : "Request failed";
        return sanitized(status, headers, message, request);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Object> handleResponseStatus(ResponseStatusException ex, WebRequest request) {
        HttpStatusCode status = ex.getStatusCode();
        String message = ex.getReason() != null && !ex.getReason().isBlank()
                ? ex.getReason()
                : resolveReasonPhrase(status);
        return sanitized(status, ex.getHeaders(), message, request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> unexpected(Exception exception, WebRequest request) {
        return sanitized(HttpStatus.INTERNAL_SERVER_ERROR, new HttpHeaders(), "Unexpected error", request);
    }

    private ResponseEntity<Object> sanitized(
            HttpStatusCode status,
            HttpHeaders headers,
            String message,
            WebRequest request
    ) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("timestamp", Instant.now().toString());
        payload.put("status", status.value());
        payload.put("error", resolveReasonPhrase(status));
        payload.put("message", message);
        String path = "/api/v1/finance/wallets";
        if (request instanceof ServletWebRequest servlet) {
            Object pattern = servlet.getRequest().getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            if (pattern != null && SAFE_ROUTE_PATTERNS.contains(pattern.toString())) {
                path = pattern.toString();
            }
        }
        payload.put("path", path);
        var safeHeaders = new HttpHeaders();
        if (headers != null) {
            safeHeaders.putAll(headers);
        }
        safeHeaders.setCacheControl("no-store");
        return new ResponseEntity<>(payload, safeHeaders, status);
    }

    private static String resolveReasonPhrase(HttpStatusCode status) {
        HttpStatus resolved = HttpStatus.resolve(status.value());
        return resolved == null ? "Request failed" : resolved.getReasonPhrase();
    }
}
