package com.moneylens.backend.transaction;

import com.moneylens.backend.transaction.dto.ReceiptBreakdown;
import com.moneylens.backend.transaction.dto.TransactionItemResponse;

import java.util.List;
import java.util.Optional;
import java.sql.Statement;
import java.sql.Types;
import java.sql.ResultSet;
import java.sql.SQLException;
import com.moneylens.backend.transaction.dto.CreateTransactionRequest;
import com.moneylens.backend.transaction.dto.UpdateTransactionRequest;
import org.springframework.jdbc.support.GeneratedKeyHolder;

import com.moneylens.backend.transaction.dto.TransactionResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TransactionRepository {
    public void insertItems(long id, long userId,
            List<TransactionItemResponse> items) {
        if (items.isEmpty()) return;
        jdbcTemplate.batchUpdate("""
                INSERT INTO transaction_items
                    (transaction_id, user_id, line_index, item_name, unit, quantity, unit_price, line_total, discount_amount)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, items, items.size(), (statement, item) -> {
            statement.setLong(1, id);
            statement.setLong(2, userId);
            statement.setInt(3, item.lineIndex());
            statement.setString(4, item.itemName());
            statement.setString(5, item.unit());
            statement.setBigDecimal(6, item.quantity());
            statement.setBigDecimal(7, item.unitPrice());
            statement.setBigDecimal(8, item.lineTotal());
            statement.setBigDecimal(9, item.discountAmount());
        });
    }

    public List<TransactionItemResponse> findItems(long id, long userId) {
        return jdbcTemplate.query("""
                SELECT i.line_index, i.item_name, i.unit, i.quantity, i.unit_price, i.line_total, i.discount_amount
                FROM transaction_items i
                JOIN transactions t ON t.transaction_id = i.transaction_id AND t.user_id = i.user_id
                WHERE i.transaction_id = ? AND i.user_id = ? AND t.deleted_at IS NULL
                ORDER BY i.line_index
                """, (rs, rowNum) -> new TransactionItemResponse(
                rs.getInt("line_index"), rs.getString("item_name"), rs.getString("unit"),
                rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_price"), rs.getBigDecimal("line_total"),
                rs.getBigDecimal("discount_amount")),
                id, userId);
    }

    public void saveReceiptBreakdown(long id, long userId, ReceiptBreakdown breakdown) {
        jdbcTemplate.update("""
                UPDATE transactions SET subtotal_amount = ?, discount_amount = ?, tax_amount = ?, vat_mode = ?
                WHERE transaction_id = ? AND user_id = ? AND deleted_at IS NULL
                """, breakdown.subtotalAmount(), breakdown.discountAmount(), breakdown.taxAmount(),
                breakdown.vatMode().name(), id, userId);
    }

    public ReceiptBreakdown findReceiptBreakdown(long id, long userId) {
        return jdbcTemplate.query("""
                SELECT subtotal_amount, discount_amount, tax_amount, vat_mode FROM transactions
                WHERE transaction_id = ? AND user_id = ? AND deleted_at IS NULL AND vat_mode IS NOT NULL
                """, (rs, rowNum) -> new ReceiptBreakdown(rs.getBigDecimal("subtotal_amount"),
                rs.getBigDecimal("discount_amount"), rs.getBigDecimal("tax_amount"),
                ReceiptBreakdown.VatMode.valueOf(rs.getString("vat_mode"))), id, userId)
                .stream().findFirst().orElse(null);
    }
    private final JdbcTemplate jdbcTemplate;

    public TransactionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Acquires a shared (S) lock on {@code users(user_id)}. This conflicts with exclusive
     * {@code FOR UPDATE} locks used by CategoryService / WalletService / TransactionWalletService
     * (enforcing {@code users -> categories / transactions} ordering), while staying compatible
     * with {@code IdempotencyWorker}'s {@code fk_ti_user} S lock and concurrent same-user writes.
     */
    public boolean lockUser(long userId) {
        return !jdbcTemplate.query(
                "SELECT user_id FROM users WHERE user_id = ? LOCK IN SHARE MODE",
                (rs, rowNum) -> rs.getLong("user_id"),
                userId
        ).isEmpty();
    }

    public record CategoryForCreation(String type, boolean active) {}

    public Optional<CategoryForCreation> findVisibleCategoryForUpdate(long categoryId, long userId) {
        return jdbcTemplate.query("""
                SELECT type, is_active FROM categories
                WHERE category_id = ? AND (user_id = ? OR user_id IS NULL)
                FOR UPDATE
                """, (rs, rowNum) -> new CategoryForCreation(rs.getString("type"),
                        rs.getBoolean("is_active")), categoryId, userId).stream().findFirst();
    }

    public long insertManual(long userId, CreateTransactionRequest request) {
        String sql = """
                INSERT INTO transactions
                    (user_id, category_id, transaction_type, title, amount, transaction_date, note,
                     source_type, source_snap_id, merchant_name, deleted_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'MANUAL', NULL, NULL, NULL)
                """;
        var keys = new GeneratedKeyHolder();
        int count = jdbcTemplate.update(connection -> {
            var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, userId);
            if (request.categoryId() == null) statement.setNull(2, Types.BIGINT);
            else statement.setLong(2, request.categoryId());
            statement.setString(3, request.transactionType());
            statement.setString(4, request.title());
            statement.setBigDecimal(5, request.amount());
            statement.setObject(6, request.transactionDate());
            statement.setString(7, request.note());
            return statement;
        }, keys);
        Number id = keys.getKey();
        if (count != 1 || id == null || id.longValue() <= 0) {
            throw new IllegalStateException("Transaction creation did not return a generated ID");
        }
        return id.longValue();
    }

    public TransactionResponse findCreatedByIdAndUserId(long id, long userId) {
        return jdbcTemplate.queryForObject("""
                SELECT transaction_id, category_id, transaction_type, title, amount,
                       merchant_name, transaction_date, note, source_type
                FROM transactions
                WHERE transaction_id = ? AND user_id = ? AND deleted_at IS NULL
                """, (rs, rowNum) -> mapTransaction(rs), id, userId);
    }

    public Optional<TransactionResponse> findByIdAndUserId(long id, long userId) {
        String sql = """
                SELECT transaction_id, category_id, transaction_type, title, amount,
                       merchant_name, transaction_date, note, source_type
                FROM transactions
                WHERE transaction_id = ? AND user_id = ? AND deleted_at IS NULL
                """;
        return jdbcTemplate.query(sql, (rs, rowNum) -> mapTransaction(rs), id, userId).stream().findFirst();
    }

    public record ExistingTransactionForUpdate(String sourceType) {}

    public Optional<ExistingTransactionForUpdate> findExistingForUpdate(long transactionId, long userId) {
        String sql = """
                SELECT source_type
                FROM transactions
                WHERE transaction_id = ? AND user_id = ? AND deleted_at IS NULL
                FOR UPDATE
                """;
        return jdbcTemplate.query(sql, (rs, rowNum) ->
                new ExistingTransactionForUpdate(rs.getString("source_type")),
                transactionId, userId).stream().findFirst();
    }

    public int updateManual(long transactionId, long userId, UpdateTransactionRequest request) {
        String sql = """
                UPDATE transactions
                SET category_id = ?,
                    transaction_type = ?,
                    title = ?,
                    amount = ?,
                    transaction_date = ?,
                    note = ?
                WHERE transaction_id = ?
                  AND user_id = ?
                  AND deleted_at IS NULL
                  AND source_type = 'MANUAL'
                """;
        return jdbcTemplate.update(connection -> {
            var statement = connection.prepareStatement(sql);
            if (request.categoryId() == null) statement.setNull(1, Types.BIGINT);
            else statement.setLong(1, request.categoryId());
            statement.setString(2, request.transactionType());
            statement.setString(3, request.title());
            statement.setBigDecimal(4, request.amount());
            statement.setObject(5, request.transactionDate());
            statement.setString(6, request.note());
            statement.setLong(7, transactionId);
            statement.setLong(8, userId);
            return statement;
        });
    }

    public int softDelete(long transactionId, long userId) {
        String sql = """
                UPDATE transactions
                SET deleted_at = CURRENT_TIMESTAMP()
                WHERE transaction_id = ?
                  AND user_id = ?
                  AND deleted_at IS NULL
                """;
        return jdbcTemplate.update(sql, transactionId, userId);
    }

    private TransactionResponse mapTransaction(ResultSet rs) throws SQLException {
        return new TransactionResponse(rs.getLong("transaction_id"),
                rs.getObject("category_id", Long.class), rs.getString("transaction_type"),
                rs.getString("title"), rs.getBigDecimal("amount"), rs.getString("merchant_name"),
                rs.getObject("transaction_date", java.time.LocalDateTime.class),
                rs.getString("note"), rs.getString("source_type"));
    }

    public List<TransactionResponse> findByUserId(long userId) {
        // Keep ownership and soft-delete filtering in SQL, before rows leave the database.
        String sql = """
                SELECT transactions.transaction_id, transactions.category_id,
                       transactions.transaction_type, transactions.title,
                       transactions.amount, transactions.merchant_name,
                       transactions.transaction_date, transactions.note,
                       transactions.source_type
                FROM transactions
                WHERE transactions.user_id = ?
                  AND transactions.deleted_at IS NULL
                ORDER BY transaction_date DESC, transaction_id DESC
                """;

        return jdbcTemplate.query(sql, (rs, rowNum) -> new TransactionResponse(
                rs.getLong("transaction_id"),
                rs.getObject("category_id", Long.class),
                rs.getString("transaction_type"),
                rs.getString("title"),
                rs.getBigDecimal("amount"),
                rs.getString("merchant_name"),
                // SQL DATETIME is a wall-clock value, not an instant in a timezone.
                rs.getObject("transaction_date", java.time.LocalDateTime.class),
                rs.getString("note"),
                rs.getString("source_type")
        ), userId);
    }
}
