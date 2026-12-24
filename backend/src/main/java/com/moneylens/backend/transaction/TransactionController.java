package com.moneylens.backend.transaction;

import java.util.List;
import jakarta.validation.Valid;
import com.moneylens.backend.transaction.dto.CreateTransactionRequest;
import com.moneylens.backend.transaction.dto.UpdateTransactionRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;

import com.moneylens.backend.transaction.dto.TransactionResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/transactions")
public class TransactionController {
    private final TransactionService transactionService;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.beans.factory.ObjectProvider<IdempotencyService> idempotency;


    public TransactionController(TransactionService transactionService) {
        this.transactionService = transactionService;
    }

    @PostMapping
    public ResponseEntity<?> create(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateTransactionRequest request,
            @org.springframework.web.bind.annotation.RequestHeader org.springframework.http.HttpHeaders headers) {
        var enabled = idempotency.getIfAvailable();
        if (enabled != null) {
            var result = enabled.create(jwt.getSubject(), headers.get("Idempotency-Key"), request);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .header("Cache-Control", "no-store")
                    .header("Idempotency-Replayed", Boolean.toString(result.replayed()))
                    .body(result.body());
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(transactionService.createForSubject(jwt.getSubject(), request));
    }

    @GetMapping
    public List<TransactionResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return transactionService.findForSubject(jwt.getSubject());
    }

    @GetMapping("/{id}")
    public TransactionResponse get(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("id") long id) {
        return transactionService.findByIdForSubject(jwt.getSubject(), id);
    }

    @PutMapping("/{id}")
    public TransactionResponse update(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("id") long id,
            @Valid @RequestBody UpdateTransactionRequest request) {
        return transactionService.updateForSubject(jwt.getSubject(), id, request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable("id") long id) {
        transactionService.deleteForSubject(jwt.getSubject(), id);
        return ResponseEntity.noContent().build();
    }
}
