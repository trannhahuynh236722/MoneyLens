package com.moneylens.backend.transaction;

import com.moneylens.backend.transaction.dto.CreateTransactionRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnProperty(name = "moneylens.transactions.idempotency-enabled", havingValue = "true")
public class IdempotencyWorker {
    private final JdbcTemplate jdbc;
    private final TransactionService transactions;
    private final ObjectMapper json;
    public IdempotencyWorker(JdbcTemplate jdbc, TransactionService transactions, ObjectMapper json) {
        this.jdbc = jdbc; this.transactions = transactions; this.json = json;
    }
    static final class DuplicateClaim extends RuntimeException {}

    @Transactional(rollbackFor = Exception.class, timeout = 10)
    public IdempotencyService.Result create(long user, String key, byte[] hash, CreateTransactionRequest request) {
        byte[] keyBytes = key.getBytes(StandardCharsets.US_ASCII);
        try {
            jdbc.update("""
                    SET STATEMENT innodb_lock_wait_timeout=5 FOR INSERT INTO transaction_idempotency
                    (user_id,idempotency_key,fingerprint_version,request_fingerprint,state,created_at)
                    VALUES (?,?,1,?,'PENDING',UTC_TIMESTAMP(6))
                    """, user, keyBytes, hash);
        } catch (DuplicateKeyException ex) {
            throw new DuplicateClaim();
        }
        // Also runs if a later refactor returns early: PENDING must never commit.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                Integer completed = jdbc.queryForObject("""
                        SELECT COUNT(*) FROM transaction_idempotency
                        WHERE user_id=? AND idempotency_key=? AND state='COMPLETED'
                        """, Integer.class, user, keyBytes);
                if (completed == null || completed != 1) throw unavailable();
            }
        });
        var response = transactions.createForSubject(Long.toString(user), request);
        String body = serialize(response);
        complete(user, keyBytes, hash, response.transactionId(), body);
        return new IdempotencyService.Result(body, false);
    }

    public String serialize(com.moneylens.backend.transaction.dto.TransactionResponse response) {
        return json.writeValueAsString(response);
    }

    public void complete(long user, byte[] key, byte[] hash, long id, String body) {
        int updated = jdbc.update("""
                UPDATE transaction_idempotency SET state='COMPLETED',transaction_id=?,
                response_version=1,response_status=201,response_body=?,completed_at=UTC_TIMESTAMP(6)
                WHERE user_id=? AND idempotency_key=? AND fingerprint_version=1
                AND request_fingerprint=? AND state='PENDING'
                """, id, body, user, key, hash);
        if (updated != 1) throw unavailable();
    }

    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW, timeout = 10)
    public IdempotencyService.Result replay(long user, String key, byte[] hash) {
        return jdbc.query("""
                SELECT fingerprint_version,request_fingerprint,state,transaction_id,
                response_version,response_status,response_body FROM transaction_idempotency
                WHERE user_id=? AND idempotency_key=? FOR UPDATE
                """, rs -> {
            if (!rs.next() || rs.getInt("fingerprint_version") != 1
                    || !"COMPLETED".equals(rs.getString("state"))
                    || rs.getInt("response_version") != 1 || rs.getInt("response_status") != 201)
                throw unavailable();
            if (!MessageDigest.isEqual(hash, rs.getBytes("request_fingerprint")))
                throw new IdempotencyFailure(409, "IDEMPOTENCY_PAYLOAD_MISMATCH");
            String body = rs.getString("response_body");
            try {
                var snapshot = json.readTree(body);
                if (snapshot.get("transactionId").asLong() != rs.getLong("transaction_id"))
                    throw unavailable();
            } catch (RuntimeException ex) { throw unavailable(); }
            return new IdempotencyService.Result(body, true);
        }, user, key.getBytes(StandardCharsets.US_ASCII));
    }
    private static IdempotencyFailure unavailable() {
        return new IdempotencyFailure(503, "IDEMPOTENCY_TEMPORARILY_UNAVAILABLE");
    }
}
