package com.moneylens.backend.smartsnap.scan;

import com.moneylens.backend.smartsnap.scan.dto.ConfirmScanTransactionRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Canonical endpoint for confirming an explicitly reviewed Smart Snap scan into a financial EXPENSE transaction.
 * Preserves POST /api/transactions for MANUAL transactions completely unchanged.
 */
@RestController
@RequestMapping("/api/v1/smart-snap")
public class SmartSnapScanTransactionController {

    private final SmartSnapScanTransactionService service;

    public SmartSnapScanTransactionController(SmartSnapScanTransactionService service) {
        this.service = service;
    }

    @PostMapping("/confirm-scan-transaction")
    public ResponseEntity<String> confirmScanTransaction(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader HttpHeaders headers,
            @RequestBody ConfirmScanTransactionRequest request
    ) {
        long userId = resolveUserId(jwt);
        var result = service.confirmScanTransaction(userId, headers.get("Idempotency-Key"), request);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .cacheControl(CacheControl.noStore())
                .header("Idempotency-Replayed", Boolean.toString(result.replayed()))
                .body(result.responseJson());
    }

    @GetMapping("/scan-transaction-commits/{clientUuid}")
    public ResponseEntity<SmartSnapScanTransactionService.CommitProof> lookupCommit(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String clientUuid,
            @RequestHeader HttpHeaders headers
    ) {
        var proof = service.lookupCommit(resolveUserId(jwt), clientUuid,
                headers.get("Idempotency-Key"), headers.getFirst("Smart-Snap-Request-Fingerprint"));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(proof);
    }

    static long resolveUserId(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) {
            throw new SmartSnapScanTransactionException(
                    HttpStatus.UNAUTHORIZED,
                    "UNAUTHORIZED",
                    "Authentication is required"
            );
        }
        try {
            long userId = Long.parseLong(jwt.getSubject());
            if (userId <= 0) {
                throw new NumberFormatException("Non-positive subject");
            }
            return userId;
        } catch (NumberFormatException ex) {
            throw new SmartSnapScanTransactionException(
                    HttpStatus.UNAUTHORIZED,
                    "INVALID_AUTHENTICATED_USER",
                    "Invalid authenticated user subject"
            );
        }
    }
}
