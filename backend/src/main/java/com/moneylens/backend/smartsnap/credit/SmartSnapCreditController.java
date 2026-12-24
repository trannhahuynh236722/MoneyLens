package com.moneylens.backend.smartsnap.credit;

import com.moneylens.backend.smartsnap.credit.dto.CreditHistoryResponse;
import com.moneylens.backend.smartsnap.credit.dto.CreditSummaryResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public REST endpoints for Smart Snap credit summary, bounded ledger history,
 * and idempotent one-time entitlement initialization.
 * Reserve, commit, release, and recovery operations are strictly internal and never exposed here.
 */
@RestController
@RequestMapping("/api/v1/smart-snap")
public class SmartSnapCreditController {

    private final SmartSnapCreditService creditService;
    private final SmartSnapEntitlementInitializer entitlementInitializer;

    public SmartSnapCreditController(
            SmartSnapCreditService creditService,
            SmartSnapEntitlementInitializer entitlementInitializer
    ) {
        this.creditService = creditService;
        this.entitlementInitializer = entitlementInitializer;
    }

    @GetMapping("/credits")
    public ResponseEntity<CreditSummaryResponse> getCredits(@AuthenticationPrincipal Jwt jwt) {
        long userId = resolveUserId(jwt);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(creditService.getCreditSummary(userId));
    }

    @PostMapping("/entitlements/initialize")
    public ResponseEntity<CreditSummaryResponse> initializeEntitlement(@AuthenticationPrincipal Jwt jwt) {
        long userId = resolveUserId(jwt);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(entitlementInitializer.initializeForUser(userId));
    }

    @GetMapping("/credits/history")
    public ResponseEntity<CreditHistoryResponse> getCreditHistory(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "limit", required = false) Integer limit
    ) {
        long userId = resolveUserId(jwt);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(creditService.getCreditHistory(userId, limit));
    }

    static long resolveUserId(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) {
            throw new SmartSnapCreditException(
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
            throw new SmartSnapCreditException(
                    HttpStatus.UNAUTHORIZED,
                    "INVALID_AUTHENTICATED_USER",
                    "Invalid authenticated user subject"
            );
        }
    }
}
