package com.moneylens.backend.savings;

import com.moneylens.backend.savings.dto.CreateSavingsContributionRequest;
import com.moneylens.backend.savings.dto.SavingsContributionResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/finance/savings-goals/{goalId}/contributions")
public class SavingsContributionController {

    private final SavingsContributionService contributionService;

    public SavingsContributionController(SavingsContributionService contributionService) {
        this.contributionService = contributionService;
    }

    @GetMapping
    public ResponseEntity<List<SavingsContributionResponse>> list(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("goalId") long goalId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(contributionService.listForSubject(requireSubject(jwt), goalId));
    }

    @GetMapping("/{contributionId}")
    public ResponseEntity<SavingsContributionResponse> get(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("goalId") long goalId,
            @PathVariable("contributionId") long contributionId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(contributionService.getForSubject(requireSubject(jwt), goalId, contributionId));
    }

    @PostMapping
    public ResponseEntity<SavingsContributionResponse> create(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("goalId") long goalId,
            @Valid @RequestBody CreateSavingsContributionRequest request
    ) {
        var result = contributionService.createForSubject(requireSubject(jwt), goalId, request);
        if (!result.created()) {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .header("Idempotency-Replayed", "true")
                    .body(result.contribution());
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .header("Idempotency-Replayed", "false")
                .body(result.contribution());
    }

    @DeleteMapping("/{contributionId}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("goalId") long goalId,
            @PathVariable("contributionId") long contributionId
    ) {
        contributionService.deleteForSubject(requireSubject(jwt), goalId, contributionId);
        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .build();
    }

    private static String requireSubject(Jwt jwt) {
        if (jwt == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }
        return jwt.getSubject();
    }
}
