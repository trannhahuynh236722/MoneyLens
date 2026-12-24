package com.moneylens.backend.transaction;

import java.util.List;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import com.moneylens.backend.transaction.dto.CreateTransactionRequest;
import com.moneylens.backend.transaction.dto.TransactionItemResponse;
import com.moneylens.backend.transaction.dto.UpdateTransactionRequest;
import org.springframework.transaction.annotation.Transactional;

import com.moneylens.backend.transaction.dto.TransactionResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TransactionService {
    private final TransactionRepository transactionRepository;

    public TransactionService(TransactionRepository transactionRepository) {
        this.transactionRepository = transactionRepository;
    }

    public List<TransactionResponse> findForSubject(String subject) {
        return transactionRepository.findByUserId(resolveUserId(subject));
    }

    @Transactional(readOnly = true)
    public TransactionResponse findByIdForSubject(String subject, long transactionId) {
        long userId = resolveUserId(subject);
        if (transactionId <= 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction not found");
        }
        return transactionRepository.findByIdAndUserId(transactionId, userId)
                .map(transaction -> transaction.withItems(transactionRepository.findItems(transactionId, userId),
                        transactionRepository.findReceiptBreakdown(transactionId, userId)))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction not found"));
    }

    @Transactional
    public TransactionResponse updateForSubject(String subject, long transactionId, UpdateTransactionRequest request) {
        long userId = resolveUserId(subject);
        if (transactionId <= 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction not found");
        }
        validateUpdate(request);
        var normalized = new UpdateTransactionRequest(request.transactionType(), request.title().strip(),
                request.amount().setScale(2, RoundingMode.UNNECESSARY), request.transactionDate(),
                request.categoryId(), request.note());

        // Acquire users(userId) S lock BEFORE transactions/categories X locks (conflicts with Category/Wallet/Assign X locks).
        if (!transactionRepository.lockUser(userId)) {
            throw invalidSubject();
        }

        var existing = transactionRepository.findExistingForUpdate(transactionId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction not found"));

        if (!"MANUAL".equals(existing.sourceType())) {
            throw badRequest("Only MANUAL transactions can be updated");
        }

        if (normalized.categoryId() != null) {
            var category = transactionRepository.findVisibleCategoryForUpdate(normalized.categoryId(), userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Category not found"));
            if (!category.active()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Category is inactive");
            }
            if (!normalized.transactionType().equals(category.type())) {
                throw badRequest("Category type does not match transaction type");
            }
        }

        int count = transactionRepository.updateManual(transactionId, userId, normalized);
        if (count != 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction not found");
        }
        return transactionRepository.findByIdAndUserId(transactionId, userId)
                .map(transaction -> transaction.withItems(transactionRepository.findItems(transactionId, userId)))
                .orElseThrow(() -> new IllegalStateException("Updated transaction could not be read back"));
    }

    @Transactional
    public void deleteForSubject(String subject, long transactionId) {
        long userId = resolveUserId(subject);
        if (transactionId <= 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction not found");
        }
        if (!transactionRepository.lockUser(userId)) {
            throw invalidSubject();
        }
        int count = transactionRepository.softDelete(transactionId, userId);
        if (count != 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction not found");
        }
    }

    @Transactional
    public TransactionResponse createForSubject(String subject, CreateTransactionRequest request) {
        long userId = resolveUserId(subject);
        validateCreate(request);
        var items = normalizeItems(request);
        var normalized = new CreateTransactionRequest(request.transactionType(), request.title().strip(),
                request.amount().setScale(2, RoundingMode.UNNECESSARY), request.transactionDate(),
                request.categoryId(), request.note());

        var total = TransactionItems.calculatedTotal(items);
        if (total != null && total.compareTo(normalized.amount()) != 0) {
            throw badRequest("Amount must match the calculated items total");
        }

        // Acquire users(userId) S lock BEFORE categories X lock and INSERT (FK fk_transactions_user).
        if (!transactionRepository.lockUser(userId)) {
            throw invalidSubject();
        }

        if (normalized.categoryId() != null) {
            // Scope visibility in SQL and lock the row until INSERT/response readback commits.
            var category = transactionRepository.findVisibleCategoryForUpdate(normalized.categoryId(), userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Category not found"));
            if (!category.active()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Category is inactive");
            }
            if (!normalized.transactionType().equals(category.type())) {
                throw badRequest("Category type does not match transaction type");
            }
        }
        long id = transactionRepository.insertManual(userId, normalized);
        if (items.isEmpty()) return transactionRepository.findCreatedByIdAndUserId(id, userId);
        transactionRepository.insertItems(id, userId, items);
        return transactionRepository.findCreatedByIdAndUserId(id, userId).withItems(items);
    }

    static void validateCreate(CreateTransactionRequest request) {
        if (request == null) throw badRequest("Transaction is required");
        if (!"INCOME".equals(request.transactionType()) && !"EXPENSE".equals(request.transactionType())) {
            throw badRequest("Invalid transaction type");
        }
        if (request.title() == null || request.title().isBlank() || request.title().length() > 180) {
            throw badRequest("Title must contain 1 to 180 characters");
        }
        BigDecimal amount = request.amount();
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2
                || amount.compareTo(new BigDecimal("9999999999999.99")) > 0) {
            throw badRequest("Amount must be positive and fit DECIMAL(15,2)");
        }
        var date = request.transactionDate();
        if (date == null || date.getYear() < 1000 || date.getYear() > 9999 || date.getNano() != 0) {
            throw badRequest("Date must be a valid SQL DATETIME at second precision");
        }
        if (request.categoryId() != null && request.categoryId() <= 0) {
            throw badRequest("Invalid category ID");
        }
        if (request.note() != null && request.note().getBytes(StandardCharsets.UTF_8).length > 65535) {
            throw badRequest("Note exceeds SQL TEXT size");
        }
    }

    static List<TransactionItemResponse> normalizeItems(CreateTransactionRequest request) {
        try {
            return TransactionItems.normalize(request.items());
        } catch (IllegalArgumentException ex) {
            throw badRequest(ex.getMessage());
        }
    }

    static void validateUpdate(UpdateTransactionRequest request) {
        if (request == null) throw badRequest("Transaction is required");
        if (!"INCOME".equals(request.transactionType()) && !"EXPENSE".equals(request.transactionType())) {
            throw badRequest("Invalid transaction type");
        }
        if (request.title() == null || request.title().isBlank() || request.title().length() > 180) {
            throw badRequest("Title must contain 1 to 180 characters");
        }
        BigDecimal amount = request.amount();
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2
                || amount.compareTo(new BigDecimal("9999999999999.99")) > 0) {
            throw badRequest("Amount must be positive and fit DECIMAL(15,2)");
        }
        var date = request.transactionDate();
        if (date == null || date.getYear() < 1000 || date.getYear() > 9999 || date.getNano() != 0) {
            throw badRequest("Date must be a valid SQL DATETIME at second precision");
        }
        if (request.categoryId() != null && request.categoryId() <= 0) {
            throw badRequest("Invalid category ID");
        }
        if (request.note() != null && request.note().getBytes(StandardCharsets.UTF_8).length > 65535) {
            throw badRequest("Note exceeds SQL TEXT size");
        }
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    static long resolveUserId(String subject) {
        final long userId;
        try {
            userId = Long.parseLong(subject);
        } catch (NumberFormatException ex) {
            throw invalidSubject();
        }
        if (userId <= 0) {
            throw invalidSubject();
        }
        return userId;
    }

    private static ResponseStatusException invalidSubject() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
    }
}
