package com.moneylens.backend.smartsnap.scan;

import java.time.Instant;
import java.util.LinkedHashMap;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Sanitized error responses for Smart Snap scan transaction confirmation.
 * Emits stable machine-readable errorCode and never leaks SQL, stacktraces, or raw client input.
 */
@RestControllerAdvice(assignableTypes = SmartSnapScanTransactionController.class)
public class SmartSnapScanTransactionExceptionHandler extends ResponseEntityExceptionHandler {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(SmartSnapScanTransactionExceptionHandler.class);

    private static final String CANONICAL_PATH = "/api/v1/smart-snap/confirm-scan-transaction";

    @ExceptionHandler(SmartSnapScanTransactionException.class)
    public ResponseEntity<Object> handleScanTxException(SmartSnapScanTransactionException ex, WebRequest request) {
        log.error("ScanTxException: status={}, errorCode={}, msg={}", ex.status(), ex.errorCode(), ex.getMessage(), ex);
        return buildSanitized(ex.status(), ex.errorCode(), ex.getMessage(), new HttpHeaders(), request);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Object> handleResponseStatus(ResponseStatusException ex, WebRequest request) {
        HttpStatusCode status = ex.getStatusCode();
        String code = switch (status.value()) {
            case 401 -> "INVALID_AUTHENTICATED_USER";
            case 403 -> "SCAN_TRANSACTION_FORBIDDEN";
            case 404 -> "RESOURCE_NOT_FOUND";
            case 409 -> "SCAN_TRANSACTION_CONFLICT";
            default -> status.is4xxClientError() ? "INVALID_SCAN_TRANSACTION_REQUEST" : "SCAN_TRANSACTION_FAILED";
        };
        String message = ex.getReason() != null && !ex.getReason().isBlank() ? ex.getReason() : "Request failed";
        return buildSanitized(status, code, message, new HttpHeaders(), request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception,
            Object body,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        String errorCode = status.is4xxClientError() ? "INVALID_SCAN_TRANSACTION_REQUEST" : "SCAN_TRANSACTION_FAILED";
        String message = status.is4xxClientError() ? "Invalid scan transaction request" : "Request failed";
        return buildSanitized(status, errorCode, message, headers, request);
    }

    @ExceptionHandler({DataAccessResourceFailureException.class, CannotCreateTransactionException.class})
    public ResponseEntity<Object> databaseUnavailable(Exception exception, WebRequest request) {
        return buildSanitized(HttpStatus.SERVICE_UNAVAILABLE, "SCAN_TRANSACTION_STORAGE_UNAVAILABLE",
                "Smart Snap storage is temporarily unavailable", new HttpHeaders(), request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> unexpected(Exception exception, WebRequest request) {
        log.error("Unexpected exception in confirm-scan-transaction: ", exception);
        return buildSanitized(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "SCAN_TRANSACTION_INTERNAL_ERROR",
                "Unexpected error",
                new HttpHeaders(), request
        );
    }

    private ResponseEntity<Object> buildSanitized(
            HttpStatusCode status,
            String errorCode,
            String message,
            HttpHeaders headers, WebRequest request
    ) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("timestamp", Instant.now().toString());
        payload.put("status", status.value());
        HttpStatus resolved = HttpStatus.resolve(status.value());
        payload.put("error", resolved == null ? "Request failed" : resolved.getReasonPhrase());
        payload.put("errorCode", errorCode);
        payload.put("message", message);
        payload.put("path", request.getDescription(false).contains("/scan-transaction-commits/")
                ? "/api/v1/smart-snap/scan-transaction-commits/{clientUuid}" : CANONICAL_PATH);

        var safeHeaders = new HttpHeaders();
        if (headers != null) {
            safeHeaders.putAll(headers);
        }
        safeHeaders.setCacheControl("no-store");
        return new ResponseEntity<>(payload, safeHeaders, status);
    }
}
