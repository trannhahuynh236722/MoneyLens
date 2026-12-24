package com.moneylens.backend.wallet.assignment;

import com.moneylens.backend.category.AuthenticatedUserResolver;
import com.moneylens.backend.wallet.assignment.TransactionWalletRepository.ExistingAssignmentRow;
import com.moneylens.backend.wallet.assignment.TransactionWalletRepository.TransactionOwnerRow;
import com.moneylens.backend.wallet.assignment.TransactionWalletRepository.TransactionWalletView;
import com.moneylens.backend.wallet.assignment.TransactionWalletRepository.WalletOwnerRow;
import com.moneylens.backend.wallet.assignment.dto.AssignTransactionWalletRequest;
import com.moneylens.backend.wallet.assignment.dto.TransactionWalletResponse;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TransactionWalletService {

    private final TransactionWalletRepository repository;
    private final AuthenticatedUserResolver userResolver;

    public TransactionWalletService(
            TransactionWalletRepository repository,
            AuthenticatedUserResolver userResolver
    ) {
        this.repository = repository;
        this.userResolver = userResolver;
    }

    public TransactionWalletResponse getForSubject(String subject, long transactionId) {
        long userId = userResolver.resolveUserId(subject);
        if (transactionId <= 0) {
            throw notFound("Transaction not found");
        }
        return repository.findActiveTransactionWalletView(transactionId, userId)
                .map(TransactionWalletService::toResponse)
                .orElseThrow(() -> notFound("Transaction not found"));
    }

    /**
     * Lock order matches WalletService (users -> wallets) before transactions -> assignment,
     * preventing deadlocks across concurrent wallet archive, soft-delete, and assignment requests.
     */
    @Transactional
    public TransactionWalletResponse assignForSubject(
            String subject,
            long transactionId,
            AssignTransactionWalletRequest request
    ) {
        long userId = userResolver.resolveUserId(subject);
        if (request == null || request.walletId() == null || request.walletId() <= 0) {
            throw badRequest("Valid walletId is required");
        }
        if (transactionId <= 0) {
            throw notFound("Transaction not found");
        }

        if (!repository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }

        WalletOwnerRow wallet = repository.findWalletForUpdate(request.walletId())
                .orElseThrow(() -> notFound("Wallet not found"));
        if (wallet.userId() != userId) {
            throw notFound("Wallet not found");
        }

        TransactionOwnerRow transaction = repository.findTransactionForUpdate(transactionId)
                .orElseThrow(() -> notFound("Transaction not found"));
        if (transaction.userId() != userId || transaction.deleted()) {
            throw notFound("Transaction not found");
        }

        // User-level and transaction-level X locks are already held; avoid FOR UPDATE gap locks on missing rows.
        Optional<ExistingAssignmentRow> existing = repository.findAssignment(transactionId);
        boolean sameWallet = existing.isPresent() && existing.get().walletId() == wallet.walletId();
        if (!wallet.active() && !sameWallet) {
            throw conflict("Archived wallet cannot be assigned to a transaction");
        }

        try {
            if (existing.isEmpty()) {
                int inserted = repository.insertAssignment(transactionId, wallet.walletId(), userId);
                if (inserted != 1) {
                    throw new IllegalStateException("Assignment insert did not affect exactly one row");
                }
            } else if (!sameWallet) {
                int updated = repository.updateAssignment(transactionId, wallet.walletId(), userId);
                if (updated != 1) {
                    throw notFound("Transaction not found");
                }
            }
        } catch (DataIntegrityViolationException ex) {
            throw conflict("Transaction wallet association violates integrity constraints");
        }

        return repository.findActiveTransactionWalletView(transactionId, userId)
                .map(TransactionWalletService::toResponse)
                .orElseThrow(() -> new IllegalStateException("Assigned transaction wallet could not be read back"));
    }

    @Transactional
    public void unassignForSubject(String subject, long transactionId) {
        long userId = userResolver.resolveUserId(subject);
        if (transactionId <= 0) {
            throw notFound("Transaction not found");
        }
        if (!repository.lockUser(userId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
        }
        TransactionOwnerRow transaction = repository.findTransactionForUpdate(transactionId)
                .orElseThrow(() -> notFound("Transaction not found"));
        if (transaction.userId() != userId || transaction.deleted()) {
            throw notFound("Transaction not found");
        }
        if (repository.findAssignment(transactionId).isPresent()) {
            repository.deleteAssignment(transactionId, userId);
        }
    }

    static TransactionWalletResponse toResponse(TransactionWalletView view) {
        boolean assigned = view.walletId() != null;
        Boolean walletArchived = view.walletActive() == null ? null : !view.walletActive();
        return new TransactionWalletResponse(
                view.transactionId(),
                assigned,
                view.walletId(),
                view.walletName(),
                view.walletKind(),
                view.walletActive(),
                walletArchived,
                view.assignedAt(),
                view.updatedAt()
        );
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    private static ResponseStatusException notFound(String reason) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, reason);
    }
}
