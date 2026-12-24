package com.moneylens.backend.wallet.transfer;

import com.moneylens.backend.wallet.transfer.dto.CreateWalletTransferRequest;
import com.moneylens.backend.wallet.transfer.dto.WalletTransferResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/finance/wallet-transfers")
public class WalletTransferController {

    private final WalletTransferService walletTransferService;

    public WalletTransferController(WalletTransferService walletTransferService) {
        this.walletTransferService = walletTransferService;
    }

    @GetMapping
    public ResponseEntity<List<WalletTransferResponse>> list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "walletId", required = false) Long walletId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(walletTransferService.listForSubject(requireSubject(jwt), walletId));
    }

    @GetMapping("/{transferId}")
    public ResponseEntity<WalletTransferResponse> get(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("transferId") long transferId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(walletTransferService.getForSubject(requireSubject(jwt), transferId));
    }

    @PostMapping
    public ResponseEntity<WalletTransferResponse> create(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateWalletTransferRequest request
    ) {
        var result = walletTransferService.createTransferForSubject(requireSubject(jwt), request);
        if (!result.created()) {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .header("Idempotency-Replayed", "true")
                    .body(result.transfer());
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .header("Idempotency-Replayed", "false")
                .body(result.transfer());
    }

    private static String requireSubject(Jwt jwt) {
        if (jwt == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }
        return jwt.getSubject();
    }
}
