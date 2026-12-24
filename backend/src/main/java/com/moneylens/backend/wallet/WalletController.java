package com.moneylens.backend.wallet;

import com.moneylens.backend.wallet.dto.ArchiveWalletRequest;
import com.moneylens.backend.wallet.dto.CreateWalletRequest;
import com.moneylens.backend.wallet.dto.UpdateWalletRequest;
import com.moneylens.backend.wallet.dto.WalletResponse;
import jakarta.validation.Valid;
import java.util.List;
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
@RequestMapping("/api/v1/finance/wallets")
public class WalletController {

    private final WalletService walletService;

    public WalletController(WalletService walletService) {
        this.walletService = walletService;
    }

    @GetMapping
    public List<WalletResponse> list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "includeArchived", defaultValue = "true") boolean includeArchived
    ) {
        return walletService.listForSubject(requireSubject(jwt), includeArchived);
    }

    @GetMapping("/{walletId}")
    public WalletResponse get(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("walletId") long walletId
    ) {
        return walletService.getForSubject(requireSubject(jwt), walletId);
    }

    @PostMapping
    public ResponseEntity<WalletResponse> create(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateWalletRequest request
    ) {
        var result = walletService.createForSubject(requireSubject(jwt), request);
        if (!result.created()) {
            return ResponseEntity.ok()
                    .header("Idempotency-Replayed", "true")
                    .body(result.wallet());
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .header("Idempotency-Replayed", "false")
                .body(result.wallet());
    }

    @PutMapping("/{walletId}")
    public WalletResponse update(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("walletId") long walletId,
            @Valid @RequestBody UpdateWalletRequest request
    ) {
        return walletService.updateForSubject(requireSubject(jwt), walletId, request);
    }

    @PatchMapping("/{walletId}/archive")
    public WalletResponse archive(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("walletId") long walletId,
            @Valid @RequestBody ArchiveWalletRequest request
    ) {
        return walletService.archiveForSubject(requireSubject(jwt), walletId, request);
    }

    @PatchMapping("/{walletId}/default")
    public WalletResponse setDefault(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("walletId") long walletId
    ) {
        return walletService.setDefaultForSubject(requireSubject(jwt), walletId);
    }

    private static String requireSubject(Jwt jwt) {
        if (jwt == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }
        return jwt.getSubject();
    }
}
