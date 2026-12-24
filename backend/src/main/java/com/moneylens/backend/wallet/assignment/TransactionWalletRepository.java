package com.moneylens.backend.wallet.assignment;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TransactionWalletRepository {

    private final JdbcTemplate jdbcTemplate;

    public TransactionWalletRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record WalletOwnerRow(
            long walletId,
            long userId,
            String name,
            String kind,
            boolean active
    ) {}

    public record TransactionOwnerRow(
            long transactionId,
            long userId,
            boolean deleted
    ) {}

    public record ExistingAssignmentRow(
            long transactionId,
            long walletId,
            long userId
    ) {}

    public record TransactionWalletView(
            long transactionId,
            Long walletId,
            String walletName,
            String walletKind,
            Boolean walletActive,
            Instant assignedAt,
            Instant updatedAt
    ) {}

    public boolean lockUser(long userId) {
        return !jdbcTemplate.query(
                "SELECT user_id FROM users WHERE user_id = ? FOR UPDATE",
                (rs, rowNum) -> rs.getLong("user_id"),
                userId
        ).isEmpty();
    }

    public Optional<WalletOwnerRow> findWalletForUpdate(long walletId) {
        return jdbcTemplate.query("""
                SELECT wallet_id, user_id, name, kind, is_active
                FROM wallets
                WHERE wallet_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> new WalletOwnerRow(
                rs.getLong("wallet_id"),
                rs.getLong("user_id"),
                rs.getString("name"),
                rs.getString("kind"),
                rs.getBoolean("is_active")
        ), walletId).stream().findFirst();
    }

    public Optional<TransactionOwnerRow> findTransactionForUpdate(long transactionId) {
        return jdbcTemplate.query("""
                SELECT transaction_id, user_id, deleted_at
                FROM transactions
                WHERE transaction_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> new TransactionOwnerRow(
                rs.getLong("transaction_id"),
                rs.getLong("user_id"),
                rs.getTimestamp("deleted_at") != null
        ), transactionId).stream().findFirst();
    }

    public Optional<ExistingAssignmentRow> findAssignment(long transactionId) {
        return jdbcTemplate.query("""
                SELECT transaction_id, wallet_id, user_id
                FROM transaction_wallet_assignments
                WHERE transaction_id = ?
                """, (rs, rowNum) -> new ExistingAssignmentRow(
                rs.getLong("transaction_id"),
                rs.getLong("wallet_id"),
                rs.getLong("user_id")
        ), transactionId).stream().findFirst();
    }

    public int insertAssignment(long transactionId, long walletId, long userId) {
        return jdbcTemplate.update("""
                INSERT INTO transaction_wallet_assignments (transaction_id, wallet_id, user_id)
                VALUES (?, ?, ?)
                """, transactionId, walletId, userId);
    }

    public int updateAssignment(long transactionId, long walletId, long userId) {
        return jdbcTemplate.update("""
                UPDATE transaction_wallet_assignments
                SET wallet_id = ?
                WHERE transaction_id = ? AND user_id = ?
                """, walletId, transactionId, userId);
    }

    public int deleteAssignment(long transactionId, long userId) {
        return jdbcTemplate.update("""
                DELETE FROM transaction_wallet_assignments
                WHERE transaction_id = ? AND user_id = ?
                """, transactionId, userId);
    }

    public Optional<TransactionWalletView> findActiveTransactionWalletView(long transactionId, long userId) {
        return jdbcTemplate.query("""
                SELECT t.transaction_id,
                       twa.wallet_id,
                       w.name AS wallet_name,
                       w.kind AS wallet_kind,
                       w.is_active AS wallet_active,
                       twa.created_at AS assigned_at,
                       twa.updated_at AS updated_at
                FROM transactions t
                LEFT JOIN transaction_wallet_assignments twa
                       ON twa.transaction_id = t.transaction_id
                      AND twa.user_id = t.user_id
                LEFT JOIN wallets w
                       ON w.wallet_id = twa.wallet_id
                      AND w.user_id = twa.user_id
                WHERE t.transaction_id = ?
                  AND t.user_id = ?
                  AND t.deleted_at IS NULL
                """, (rs, rowNum) -> {
            Long walletId = rs.getObject("wallet_id", Long.class);
            Boolean walletActive = walletId == null ? null : rs.getBoolean("wallet_active");
            return new TransactionWalletView(
                    rs.getLong("transaction_id"),
                    walletId,
                    rs.getString("wallet_name"),
                    rs.getString("wallet_kind"),
                    walletActive,
                    toInstant(rs.getTimestamp("assigned_at")),
                    toInstant(rs.getTimestamp("updated_at"))
            );
        }, transactionId, userId).stream().findFirst();
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
