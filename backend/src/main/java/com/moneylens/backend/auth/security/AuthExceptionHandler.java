package com.moneylens.backend.auth.security;

import com.moneylens.backend.auth.AuthController;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Set;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Never serialize exception messages, rejected values, causes, or ProblemDetail extensions. */
@RestControllerAdvice(assignableTypes = AuthController.class)
public class AuthExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Set<String> SAFE_MESSAGE_PATHS = Set.of(
            "/api/auth/register/request",
            "/api/auth/register/verify",
            "/api/auth/register/resend",
            "/api/auth/password-reset/request",
            "/api/auth/password-reset/verify",
            "/api/auth/password-reset/resend",
            "/api/auth/password-reset/confirm"
    );

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return sanitized(exception, status, headers, request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> unexpected(Exception exception, WebRequest request) {
        return sanitized(null, HttpStatus.INTERNAL_SERVER_ERROR, new HttpHeaders(), request);
    }

    private ResponseEntity<Object> sanitized(Exception exception, HttpStatusCode status,
            HttpHeaders headers, WebRequest request) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("timestamp", Instant.now().toString());
        payload.put("status", status.value());
        HttpStatus resolved = HttpStatus.resolve(status.value());
        payload.put("error", resolved == null ? "Request failed" : resolved.getReasonPhrase());
        String matchedPattern = null;
        String path = "/api/auth";
        if (request instanceof ServletWebRequest servlet) {
            Object pattern = servlet.getRequest().getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            if (pattern != null) {
                matchedPattern = pattern.toString();
            }
            if ("/api/auth/login".equals(matchedPattern)
                    || "/api/auth/register".equals(matchedPattern)
                    || "/api/auth/refresh".equals(matchedPattern)
                    || "/api/auth/logout".equals(matchedPattern)
                    || "/api/auth/logout-all".equals(matchedPattern)
                    || SAFE_MESSAGE_PATHS.contains(matchedPattern)) {
                path = matchedPattern;
            }
        }
        payload.put("path", path);

        if (matchedPattern != null && SAFE_MESSAGE_PATHS.contains(matchedPattern)) {
            String safeMessage = extractSafeMessage(exception, status);
            if (safeMessage != null) {
                payload.put("message", safeMessage);
            }
        }

        var safeHeaders = new HttpHeaders();
        safeHeaders.putAll(headers);
        safeHeaders.setCacheControl("no-store");
        return new ResponseEntity<>(payload, safeHeaders, status);
    }

    private static String extractSafeMessage(Exception exception, HttpStatusCode status) {
        if (exception == null) {
            return null;
        }
        if (!(status.is4xxClientError() || status.value() == HttpStatus.SERVICE_UNAVAILABLE.value())) {
            return null;
        }
        if (exception instanceof ResponseStatusException rse) {
            String reason = rse.getReason();
            return (reason != null && !reason.isBlank()) ? reason : null;
        }
        if (exception instanceof MethodArgumentNotValidException manve) {
            var fieldError = manve.getBindingResult().getFieldErrors().stream().findFirst().orElse(null);
            if (fieldError != null && fieldError.getDefaultMessage() != null
                    && !fieldError.getDefaultMessage().isBlank()) {
                return fieldError.getDefaultMessage();
            }
            var globalError = manve.getBindingResult().getGlobalErrors().stream().findFirst().orElse(null);
            if (globalError != null && globalError.getDefaultMessage() != null
                    && !globalError.getDefaultMessage().isBlank()) {
                return globalError.getDefaultMessage();
            }
        }
        return null;
    }
}
