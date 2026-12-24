package com.moneylens.backend.wallet.transfer;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class WalletTransferRepository {

    private final JdbcTemplate jdbcTemplate;

    public WalletTransferRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record WalletOwnerRow(
            long walletId,
            long userId,
            boolean active
    ) {}

    public record WalletTransferRow(
            long transferId,
            long userId,
            long fromWalletId,
            long toWalletId,
            long amount,
            String clientUuid,
            byte[] requestHash,
            String note,
            Instant createdAt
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
                SELECT wallet_id, user_id, is_active
                FROM wallets
                WHERE wallet_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> new WalletOwnerRow(
                rs.getLong("wallet_id"),
                rs.getLong("user_id"),
                rs.getBoolean("is_active")
        ), walletId).stream().findFirst();
    }

    public boolean walletExistsForUser(long walletId, long userId) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM wallets
                WHERE wallet_id = ? AND user_id = ?
                """, Integer.class, walletId, userId);
        return count != null && count > 0;
    }

    /** Plain consistent read without FOR UPDATE to prevent InnoDB gap-lock deadlocks across users. */
    public Optional<WalletTransferRow> findByUserIdAndClientUuid(long userId, String clientUuid) {
        return jdbcTemplate.query("""
                SELECT transfer_id, user_id, from_wallet_id, to_wallet_id, amount,
                       client_uuid, request_hash, note, created_at
                FROM wallet_transfers
                WHERE user_id = ? AND client_uuid = ?
                """, (rs, rowNum) -> mapRow(rs), userId, clientUuid).stream().findFirst();
    }

    public Optional<WalletTransferRow> findByIdAndUserId(long transferId, long userId) {
        return jdbcTemplate.query("""
                SELECT transfer_id, user_id, from_wallet_id, to_wallet_id, amount,
                       client_uuid, request_hash, note, created_at
                FROM wallet_transfers
                WHERE transfer_id = ? AND user_id = ?
                """, (rs, rowNum) -> mapRow(rs), transferId, userId).stream().findFirst();
    }

    public List<WalletTransferRow> findByUserId(long userId) {
        return jdbcTemplate.query("""
                SELECT transfer_id, user_id, from_wallet_id, to_wallet_id, amount,
                       client_uuid, request_hash, note, created_at
                FROM wallet_transfers
                WHERE user_id = ?
                ORDER BY created_at DESC, transfer_id DESC
                """, (rs, rowNum) -> mapRow(rs), userId);
    }

    public List<WalletTransferRow> findByUserIdAndWalletId(long userId, long walletId) {
        return jdbcTemplate.query("""
                SELECT transfer_id, user_id, from_wallet_id, to_wallet_id, amount,
                       client_uuid, request_hash, note, created_at
                FROM wallet_transfers
                WHERE user_id = ?
                  AND (from_wallet_id = ? OR to_wallet_id = ?)
                ORDER BY created_at DESC, transfer_id DESC
                """, (rs, rowNum) -> mapRow(rs), userId, walletId, walletId);
    }

    public long insertTransfer(
            long userId,
            long fromWalletId,
            long toWalletId,
            long amount,
            String clientUuid,
            byte[] requestHash,
            String note
    ) {
        String sql = """
                INSERT INTO wallet_transfers (
                    user_id, from_wallet_id, to_wallet_id, amount, client_uuid, request_hash, note
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """;
        var keys = new GeneratedKeyHolder();
        int count = jdbcTemplate.update(connection -> {
            var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, userId);
            statement.setLong(2, fromWalletId);
            statement.setLong(3, toWalletId);
            statement.setLong(4, amount);
            statement.setString(5, clientUuid);
            statement.setBytes(6, requestHash);
            if (note == null) {
                statement.setNull(7, Types.VARCHAR);
            } else {
                statement.setString(7, note);
            }
            return statement;
        }, keys);
        Number id = keys.getKey();
        if (count != 1 || id == null || id.longValue() <= 0) {
            throw new IllegalStateException("Wallet transfer creation did not return a generated ID");
        }
        return id.longValue();
    }

    private static WalletTransferRow mapRow(ResultSet rs) throws SQLException {
        return new WalletTransferRow(
                rs.getLong("transfer_id"),
                rs.getLong("user_id"),
                rs.getLong("from_wallet_id"),
                rs.getLong("to_wallet_id"),
                rs.getLong("amount"),
                rs.getString("client_uuid"),
                rs.getBytes("request_hash"),
                rs.getString("note"),
                toInstant(rs.getTimestamp("created_at"))
        );
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
