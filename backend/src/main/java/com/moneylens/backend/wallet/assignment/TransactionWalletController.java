package com.moneylens.backend.wallet.assignment;

import com.moneylens.backend.wallet.assignment.dto.AssignTransactionWalletRequest;
import com.moneylens.backend.wallet.assignment.dto.TransactionWalletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/finance/transactions/{transactionId}/wallet")
public class TransactionWalletController {

    private final TransactionWalletService service;

    public TransactionWalletController(TransactionWalletService service) {
        this.service = service;
    }

    @GetMapping
    public TransactionWalletResponse get(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("transactionId") long transactionId
    ) {
        return service.getForSubject(requireSubject(jwt), transactionId);
    }

    @PutMapping
    public TransactionWalletResponse assign(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("transactionId") long transactionId,
            @Valid @RequestBody AssignTransactionWalletRequest request
    ) {
        return service.assignForSubject(requireSubject(jwt), transactionId, request);
    }

    @DeleteMapping
    public ResponseEntity<Void> unassign(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("transactionId") long transactionId
    ) {
        service.unassignForSubject(requireSubject(jwt), transactionId);
        return ResponseEntity.noContent().build();
    }

    private static String requireSubject(Jwt jwt) {
        if (jwt == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }
        return jwt.getSubject();
    }
}
