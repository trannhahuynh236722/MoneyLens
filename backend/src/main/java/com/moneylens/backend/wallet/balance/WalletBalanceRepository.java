package com.moneylens.backend.wallet.balance;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class WalletBalanceRepository {

    private final JdbcTemplate jdbcTemplate;

    public WalletBalanceRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record WalletBalanceAggregateRow(
            long walletId,
            String name,
            String kind,
            long openingBalance,
            boolean defaultWallet,
            boolean active,
            BigDecimal totalAssignedIncome,
            BigDecimal totalAssignedExpense,
            long fractionalTransactionCount,
            long assignedTransactionCount,
            BigDecimal totalIncomingTransfers,
            BigDecimal totalOutgoingTransfers
    ) {}

    public Optional<WalletBalanceAggregateRow> findWalletBalanceByIdAndUserId(long walletId, long userId) {
        String sql = """
                SELECT w.wallet_id,
                       w.name,
                       w.kind,
                       w.opening_balance,
                       w.is_default,
                       w.is_active,
                       COALESCE(tx_agg.total_assigned_income, 0.00) AS total_assigned_income,
                       COALESCE(tx_agg.total_assigned_expense, 0.00) AS total_assigned_expense,
                       COALESCE(tx_agg.fractional_transaction_count, 0) AS fractional_transaction_count,
                       COALESCE(tx_agg.assigned_transaction_count, 0) AS assigned_transaction_count,
                       COALESCE(wt_in.total_incoming_transfers, 0) AS total_incoming_transfers,
                       COALESCE(wt_out.total_outgoing_transfers, 0) AS total_outgoing_transfers
                FROM wallets w
                LEFT JOIN (
                    SELECT twa.wallet_id,
                           SUM(CASE
                               WHEN t.transaction_type = 'INCOME' THEN t.amount
                               ELSE 0.00
                           END) AS total_assigned_income,
                           SUM(CASE
                               WHEN t.transaction_type = 'EXPENSE' THEN t.amount
                               ELSE 0.00
                           END) AS total_assigned_expense,
                           SUM(CASE
                               WHEN t.amount <> TRUNCATE(t.amount, 0) THEN 1
                               ELSE 0
                           END) AS fractional_transaction_count,
                           COUNT(t.transaction_id) AS assigned_transaction_count
                    FROM transaction_wallet_assignments twa
                    INNER JOIN transactions t
                            ON t.transaction_id = twa.transaction_id
                           AND t.user_id = twa.user_id
                           AND t.deleted_at IS NULL
                    WHERE twa.user_id = ?
                      AND twa.wallet_id = ?
                    GROUP BY twa.wallet_id
                ) tx_agg ON tx_agg.wallet_id = w.wallet_id
                LEFT JOIN (
                    SELECT to_wallet_id AS wallet_id,
                           SUM(amount) AS total_incoming_transfers
                    FROM wallet_transfers
                    WHERE user_id = ?
                      AND to_wallet_id = ?
                    GROUP BY to_wallet_id
                ) wt_in ON wt_in.wallet_id = w.wallet_id
                LEFT JOIN (
                    SELECT from_wallet_id AS wallet_id,
                           SUM(amount) AS total_outgoing_transfers
                    FROM wallet_transfers
                    WHERE user_id = ?
                      AND from_wallet_id = ?
                    GROUP BY from_wallet_id
                ) wt_out ON wt_out.wallet_id = w.wallet_id
                WHERE w.wallet_id = ?
                  AND w.user_id = ?
                """;
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> mapRow(rs),
                userId, walletId,
                userId, walletId,
                userId, walletId,
                walletId, userId
        ).stream().findFirst();
    }

    public List<WalletBalanceAggregateRow> findWalletBalancesByUserId(long userId, boolean includeArchived) {
        var sql = new StringBuilder("""
                SELECT w.wallet_id,
                       w.name,
                       w.kind,
                       w.opening_balance,
                       w.is_default,
                       w.is_active,
                       COALESCE(tx_agg.total_assigned_income, 0.00) AS total_assigned_income,
                       COALESCE(tx_agg.total_assigned_expense, 0.00) AS total_assigned_expense,
                       COALESCE(tx_agg.fractional_transaction_count, 0) AS fractional_transaction_count,
                       COALESCE(tx_agg.assigned_transaction_count, 0) AS assigned_transaction_count,
                       COALESCE(wt_in.total_incoming_transfers, 0) AS total_incoming_transfers,
                       COALESCE(wt_out.total_outgoing_transfers, 0) AS total_outgoing_transfers
                FROM wallets w
                LEFT JOIN (
                    SELECT twa.wallet_id,
                           SUM(CASE
                               WHEN t.transaction_type = 'INCOME' THEN t.amount
                               ELSE 0.00
                           END) AS total_assigned_income,
                           SUM(CASE
                               WHEN t.transaction_type = 'EXPENSE' THEN t.amount
                               ELSE 0.00
                           END) AS total_assigned_expense,
                           SUM(CASE
                               WHEN t.amount <> TRUNCATE(t.amount, 0) THEN 1
                               ELSE 0
                           END) AS fractional_transaction_count,
                           COUNT(t.transaction_id) AS assigned_transaction_count
                    FROM transaction_wallet_assignments twa
                    INNER JOIN transactions t
                            ON t.transaction_id = twa.transaction_id
                           AND t.user_id = twa.user_id
                           AND t.deleted_at IS NULL
                    WHERE twa.user_id = ?
                    GROUP BY twa.wallet_id
                ) tx_agg ON tx_agg.wallet_id = w.wallet_id
                LEFT JOIN (
                    SELECT to_wallet_id AS wallet_id,
                           SUM(amount) AS total_incoming_transfers
                    FROM wallet_transfers
                    WHERE user_id = ?
                    GROUP BY to_wallet_id
                ) wt_in ON wt_in.wallet_id = w.wallet_id
                LEFT JOIN (
                    SELECT from_wallet_id AS wallet_id,
                           SUM(amount) AS total_outgoing_transfers
                    FROM wallet_transfers
                    WHERE user_id = ?
                    GROUP BY from_wallet_id
                ) wt_out ON wt_out.wallet_id = w.wallet_id
                WHERE w.user_id = ?
                """);
        var params = new ArrayList<Object>();
        params.add(userId);
        params.add(userId);
        params.add(userId);
        params.add(userId);
        if (!includeArchived) {
            sql.append(" AND w.is_active = 1");
        }
        sql.append("""
                 ORDER BY w.is_active DESC,
                          w.is_default DESC,
                          w.wallet_id ASC
                """);
        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> mapRow(rs), params.toArray());
    }

    private static WalletBalanceAggregateRow mapRow(ResultSet rs) throws SQLException {
        return new WalletBalanceAggregateRow(
                rs.getLong("wallet_id"),
                rs.getString("name"),
                rs.getString("kind"),
                rs.getLong("opening_balance"),
                rs.getBoolean("is_default"),
                rs.getBoolean("is_active"),
                rs.getBigDecimal("total_assigned_income"),
                rs.getBigDecimal("total_assigned_expense"),
                rs.getLong("fractional_transaction_count"),
                rs.getLong("assigned_transaction_count"),
                rs.getBigDecimal("total_incoming_transfers"),
                rs.getBigDecimal("total_outgoing_transfers")
        );
    }
}
