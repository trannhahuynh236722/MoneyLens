package com.moneylens.backend.budget;

import com.moneylens.backend.budget.dto.CreateMonthlyBudgetRequest;
import com.moneylens.backend.budget.dto.MonthlyBudgetResponse;
import com.moneylens.backend.budget.dto.MonthlyBudgetSummaryResponse;
import com.moneylens.backend.budget.dto.UpdateMonthlyBudgetRequest;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/finance/budgets")
public class MonthlyBudgetController {

    private final MonthlyBudgetService monthlyBudgetService;

    public MonthlyBudgetController(MonthlyBudgetService monthlyBudgetService) {
        this.monthlyBudgetService = monthlyBudgetService;
    }

    @GetMapping
    public ResponseEntity<List<MonthlyBudgetResponse>> list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "month", required = false) String month
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(monthlyBudgetService.listForSubject(requireSubject(jwt), month));
    }

    @GetMapping("/summary")
    public ResponseEntity<MonthlyBudgetSummaryResponse> summary(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "month") String month
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(monthlyBudgetService.getSummaryForSubject(requireSubject(jwt), month));
    }

    @GetMapping("/{budgetId}")
    public ResponseEntity<MonthlyBudgetResponse> get(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("budgetId") long budgetId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(monthlyBudgetService.getForSubject(requireSubject(jwt), budgetId));
    }

    @PostMapping
    public ResponseEntity<MonthlyBudgetResponse> create(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateMonthlyBudgetRequest request
    ) {
        MonthlyBudgetResponse created = monthlyBudgetService.createForSubject(requireSubject(jwt), request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(created);
    }

    @PutMapping("/{budgetId}")
    public ResponseEntity<MonthlyBudgetResponse> update(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("budgetId") long budgetId,
            @Valid @RequestBody UpdateMonthlyBudgetRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(monthlyBudgetService.updateForSubject(requireSubject(jwt), budgetId, request));
    }

    @DeleteMapping("/{budgetId}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("budgetId") long budgetId
    ) {
        monthlyBudgetService.deleteForSubject(requireSubject(jwt), budgetId);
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
