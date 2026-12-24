package com.moneylens.backend.smartsnap.hybrid;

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

@RestControllerAdvice(assignableTypes = SmartSnapHybridController.class)
public class SmartSnapHybridExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Set<String> SAFE_ROUTE_PATTERNS = Set.of(
            "/api/v1/smart-snap/hybrid-analyze",
            "/api/v1/smart-snap/hybrid-status"
    );

    @ExceptionHandler(SmartSnapHybridException.class)
    public ResponseEntity<Object> handleHybridException(SmartSnapHybridException ex, WebRequest request) {
        HttpHeaders headers = new HttpHeaders();
        if (ex.retryAfterSeconds() != null && ex.retryAfterSeconds() > 0) {
            headers.set("Retry-After", Integer.toString(ex.retryAfterSeconds()));
        }
        return buildSanitized(ex.status(), ex.errorCode(), ex.getMessage(), ex.retryAfterSeconds(), headers, request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception,
            Object body,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        String errorCode = status.is4xxClientError() ? "INVALID_HYBRID_ANALYSIS_REQUEST" : "HYBRID_ANALYSIS_FAILED";
        String message = status.is4xxClientError() ? "Invalid Smart Snap Hybrid AI request" : "Request failed";
        return buildSanitized(status, errorCode, message, null, headers, request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> unexpected(Exception exception, WebRequest request) {
        return buildSanitized(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "HYBRID_INTERNAL_ERROR",
                "Unexpected error",
                null,
                new HttpHeaders(),
                request
        );
    }

    private ResponseEntity<Object> buildSanitized(
            HttpStatusCode status,
            String errorCode,
            String message,
            Integer retryAfterSeconds,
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
        if (retryAfterSeconds != null && retryAfterSeconds > 0) {
            payload.put("retryAfterSeconds", retryAfterSeconds);
        }
        String path = "/api/v1/smart-snap/hybrid-analyze";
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
