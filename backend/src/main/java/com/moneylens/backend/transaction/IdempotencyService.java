package com.moneylens.backend.transaction;

import com.moneylens.backend.transaction.dto.CreateTransactionRequest;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.dao.*;
import org.springframework.transaction.TransactionException;

@Service
@ConditionalOnProperty(name = "moneylens.transactions.idempotency-enabled", havingValue = "true")
public class IdempotencyService {
    private final IdempotencyWorker worker;
    public IdempotencyService(IdempotencyWorker worker) { this.worker = worker; }

    public record Result(String body, boolean replayed) {}
    // Reject ambient transactions: rollback must finish before replay begins.
    @Transactional(propagation = Propagation.NEVER)
    public Result create(String subject, List<String> keys, CreateTransactionRequest request) {
        if (keys == null || keys.size() != 1 || !keys.getFirst().matches(
                "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"))
            throw new IdempotencyFailure(400, "INVALID_IDEMPOTENCY_KEY");
        long user = TransactionService.resolveUserId(subject);
        byte[] hash = IdempotencyFingerprint.v1(user, request);
        try {
            try {
                return worker.create(user, keys.getFirst(), hash, request);
            } catch (IdempotencyWorker.DuplicateClaim ex) {
                return worker.replay(user, keys.getFirst(), hash);
            }
        } catch (TransientDataAccessException ex) {
            throw new IdempotencyFailure(503, "IDEMPOTENCY_TEMPORARILY_UNAVAILABLE");
        } catch (TransactionException | DataAccessResourceFailureException ex) {
            // A connection/commit failure may have happened after the server committed.
            throw new IdempotencyFailure(503, "TRANSACTION_OUTCOME_UNKNOWN");
        } catch (DataAccessException ex) {
            // MariaDB 10.4 emits HY000 for lock timeout, which Spring may leave uncategorized.
            for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
                if (cause instanceof java.sql.SQLException sql
                        && (sql.getErrorCode() == 1205 || sql.getErrorCode() == 1213))
                    throw new IdempotencyFailure(503, "IDEMPOTENCY_TEMPORARILY_UNAVAILABLE");
            }
            throw ex;
        }
    }
}
