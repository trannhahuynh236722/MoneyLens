package com.moneylens.backend.smartsnap.credit;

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
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Sanitized error responses for Smart Snap credit endpoints.
 * Emits stable machine-readable errorCode and never leaks SQL, causes, or internal details.
 */
@RestControllerAdvice(assignableTypes = SmartSnapCreditController.class)
public class SmartSnapCreditExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Set<String> SAFE_ROUTE_PATTERNS = Set.of(
            "/api/v1/smart-snap/credits",
            "/api/v1/smart-snap/entitlements/initialize",
            "/api/v1/smart-snap/credits/history"
    );

    @ExceptionHandler(SmartSnapCreditException.class)
    public ResponseEntity<Object> handleCreditException(SmartSnapCreditException ex, WebRequest request) {
        return buildSanitized(ex.status(), ex.errorCode(), ex.getMessage(), new HttpHeaders(), request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception,
            Object body,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        String errorCode = status.is4xxClientError() ? "INVALID_SMART_SNAP_REQUEST" : "SMART_SNAP_REQUEST_FAILED";
        String message = status.is4xxClientError() ? "Invalid Smart Snap request" : "Request failed";
        return buildSanitized(status, errorCode, message, headers, request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> unexpected(Exception exception, WebRequest request) {
        return buildSanitized(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "SMART_SNAP_INTERNAL_ERROR",
                "Unexpected error",
                new HttpHeaders(),
                request
        );
    }

    private ResponseEntity<Object> buildSanitized(
            HttpStatusCode status,
            String errorCode,
            String message,
            HttpHeaders headers,
            WebRequest request
    ) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("timestamp", Instant.now().toString());
        payload.put("status", status.value());
        HttpStatus resolved = HttpStatus.resolve(status.value());
        payload.put("error", resolved == null ? "Request failed" : resolved.getReasonPhrase());
        payload.put("errorCode", errorCode);
        payload.put("message", message);
        String path = "/api/v1/smart-snap/credits";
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
}
