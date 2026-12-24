package com.moneylens.backend.wallet.balance;

import com.moneylens.backend.wallet.balance.dto.WalletBalanceResponse;
import com.moneylens.backend.wallet.balance.dto.WalletBalancesSummaryResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/finance/wallets")
public class WalletBalanceController {

    private final WalletBalanceService walletBalanceService;

    public WalletBalanceController(WalletBalanceService walletBalanceService) {
        this.walletBalanceService = walletBalanceService;
    }

    @GetMapping("/balances")
    public ResponseEntity<WalletBalancesSummaryResponse> listBalances(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "includeArchived", defaultValue = "true") boolean includeArchived
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(walletBalanceService.getWalletBalancesForSubject(requireSubject(jwt), includeArchived));
    }

    @GetMapping("/{walletId}/balance")
    public ResponseEntity<WalletBalanceResponse> getBalance(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("walletId") long walletId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(walletBalanceService.getWalletBalanceForSubject(requireSubject(jwt), walletId));
    }

    private static String requireSubject(Jwt jwt) {
        if (jwt == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }
        return jwt.getSubject();
    }
}
