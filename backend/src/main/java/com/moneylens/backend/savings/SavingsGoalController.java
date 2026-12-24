package com.moneylens.backend.savings;

import com.moneylens.backend.savings.dto.ArchiveSavingsGoalRequest;
import com.moneylens.backend.savings.dto.CreateSavingsGoalRequest;
import com.moneylens.backend.savings.dto.SavingsGoalResponse;
import com.moneylens.backend.savings.dto.UpdateSavingsGoalRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/finance/savings-goals")
public class SavingsGoalController {

    private final SavingsGoalService savingsGoalService;

    public SavingsGoalController(SavingsGoalService savingsGoalService) {
        this.savingsGoalService = savingsGoalService;
    }

    @GetMapping
    public ResponseEntity<List<SavingsGoalResponse>> list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "includeArchived", defaultValue = "false") boolean includeArchived,
            @RequestParam(name = "archived", required = false) Boolean archived,
            @RequestParam(name = "status", required = false) String status
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(savingsGoalService.listForSubject(requireSubject(jwt), includeArchived, archived, status));
    }

    @GetMapping("/{goalId}")
    public ResponseEntity<SavingsGoalResponse> get(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("goalId") long goalId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(savingsGoalService.getForSubject(requireSubject(jwt), goalId));
    }

    @PostMapping
    public ResponseEntity<SavingsGoalResponse> create(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateSavingsGoalRequest request
    ) {
        var result = savingsGoalService.createForSubject(requireSubject(jwt), request);
        if (!result.created()) {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .header("Idempotency-Replayed", "true")
                    .body(result.goal());
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .header("Idempotency-Replayed", "false")
                .body(result.goal());
    }

    @PutMapping("/{goalId}")
    public ResponseEntity<SavingsGoalResponse> update(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("goalId") long goalId,
            @Valid @RequestBody UpdateSavingsGoalRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(savingsGoalService.updateForSubject(requireSubject(jwt), goalId, request));
    }

    @PatchMapping("/{goalId}/archive")
    public ResponseEntity<SavingsGoalResponse> archive(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("goalId") long goalId,
            @Valid @RequestBody ArchiveSavingsGoalRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(savingsGoalService.archiveForSubject(requireSubject(jwt), goalId, request));
    }

    private static String requireSubject(Jwt jwt) {
        if (jwt == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }
        return jwt.getSubject();
    }
}
