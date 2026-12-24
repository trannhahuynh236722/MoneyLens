package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeRequest;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeResponse;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridStatusResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authenticated backend gateway for SS-03 V2 Hybrid AI product recognition.
 * Android clients NEVER hold Gemini API keys or call Google endpoints directly.
 */
@RestController
@RequestMapping("/api/v1/smart-snap")
public class SmartSnapHybridController {

    private final HybridAnalysisOrchestrator orchestrator;

    public SmartSnapHybridController(HybridAnalysisOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @GetMapping("/hybrid-status")
    public ResponseEntity<HybridStatusResponse> getHybridStatus(@AuthenticationPrincipal Jwt jwt) {
        long userId = resolveUserId(jwt);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(orchestrator.getStatus(userId));
    }

    @PostMapping("/hybrid-analyze")
    public ResponseEntity<HybridAnalyzeResponse> analyzeHybrid(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader HttpHeaders headers,
            @RequestBody HybridAnalyzeRequest request
    ) {
        long userId = resolveUserId(jwt);
        HybridAnalyzeResponse response = orchestrator.analyze(userId, headers.get("Idempotency-Key"), request);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Idempotency-Replayed", Boolean.toString(response.replayed()))
                .body(response);
    }

    static long resolveUserId(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) {
            throw new SmartSnapHybridException(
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
            throw new SmartSnapHybridException(
                    HttpStatus.UNAUTHORIZED,
                    "INVALID_AUTHENTICATED_USER",
                    "Invalid authenticated user subject"
            );
        }
    }
}
