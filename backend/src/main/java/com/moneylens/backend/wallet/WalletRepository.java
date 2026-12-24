package com.moneylens.backend.wallet;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class WalletRepository {

    private final JdbcTemplate jdbcTemplate;

    public WalletRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record WalletRow(
            long walletId,
            long userId,
            String clientUuid,
            String name,
            String kind,
            long openingBalance,
            String iconKey,
            boolean defaultWallet,
            boolean active,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public boolean lockUser(long userId) {
        return !jdbcTemplate.query(
                "SELECT user_id FROM users WHERE user_id = ? FOR UPDATE",
                (rs, rowNum) -> rs.getLong("user_id"),
                userId
        ).isEmpty();
    }

    public List<WalletRow> findByUserId(long userId, boolean includeArchived) {
        var sql = new StringBuilder("""
                SELECT wallet_id, user_id, client_uuid, name, kind, opening_balance,
                       icon_key, is_default, is_active, created_at, updated_at
                FROM wallets
                WHERE user_id = ?
                """);
        var params = new ArrayList<Object>();
        params.add(userId);
        if (!includeArchived) {
            sql.append(" AND is_active = 1");
        }
        sql.append("""
                 ORDER BY is_active DESC,
                          is_default DESC,
                          wallet_id ASC
                """);
        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> mapRow(rs), params.toArray());
    }

    public Optional<WalletRow> findByIdAndUserId(long walletId, long userId) {
        return jdbcTemplate.query("""
                SELECT wallet_id, user_id, client_uuid, name, kind, opening_balance,
                       icon_key, is_default, is_active, created_at, updated_at
                FROM wallets
                WHERE wallet_id = ? AND user_id = ?
                """, (rs, rowNum) -> mapRow(rs), walletId, userId).stream().findFirst();
    }

    public List<WalletRow> findUserWallets(long userId) {
        return jdbcTemplate.query("""
                SELECT wallet_id, user_id, client_uuid, name, kind, opening_balance,
                       icon_key, is_default, is_active, created_at, updated_at
                FROM wallets
                WHERE user_id = ?
                ORDER BY wallet_id ASC
                """, (rs, rowNum) -> mapRow(rs), userId);
    }

    public Optional<WalletRow> findByIdForUpdate(long walletId) {
        return jdbcTemplate.query("""
                SELECT wallet_id, user_id, client_uuid, name, kind, opening_balance,
                       icon_key, is_default, is_active, created_at, updated_at
                FROM wallets
                WHERE wallet_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> mapRow(rs), walletId).stream().findFirst();
    }

    public Optional<WalletRow> findByUserIdAndClientUuid(long userId, String clientUuid) {
        return jdbcTemplate.query("""
                SELECT wallet_id, user_id, client_uuid, name, kind, opening_balance,
                       icon_key, is_default, is_active, created_at, updated_at
                FROM wallets
                WHERE user_id = ? AND client_uuid = ?
                """, (rs, rowNum) -> mapRow(rs), userId, clientUuid).stream().findFirst();
    }

    public int clearDefaultWallet(long userId) {
        return jdbcTemplate.update("""
                UPDATE wallets
                SET is_default = 0
                WHERE user_id = ? AND is_default = 1
                """, userId);
    }

    public int clearDefaultWalletExcept(long userId, long excludeWalletId) {
        return jdbcTemplate.update("""
                UPDATE wallets
                SET is_default = 0
                WHERE user_id = ? AND is_default = 1 AND wallet_id <> ?
                """, userId, excludeWalletId);
    }

    public int setDefaultWallet(long walletId, long userId, boolean defaultWallet) {
        return jdbcTemplate.update("""
                UPDATE wallets
                SET is_default = ?
                WHERE wallet_id = ? AND user_id = ?
                """, defaultWallet ? 1 : 0, walletId, userId);
    }

    public long insertWallet(
            long userId,
            String clientUuid,
            String name,
            String kind,
            long openingBalance,
            String iconKey,
            boolean defaultWallet
    ) {
        String sql = """
                INSERT INTO wallets (
                    user_id, client_uuid, name, kind, opening_balance, icon_key, is_active, is_default
                ) VALUES (?, ?, ?, ?, ?, ?, 1, ?)
                """;
        var keys = new GeneratedKeyHolder();
        int count = jdbcTemplate.update(connection -> {
            var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, userId);
            if (clientUuid == null) statement.setNull(2, Types.CHAR);
            else statement.setString(2, clientUuid);
            statement.setString(3, name);
            statement.setString(4, kind);
            statement.setLong(5, openingBalance);
            statement.setString(6, iconKey);
            statement.setBoolean(7, defaultWallet);
            return statement;
        }, keys);
        Number id = keys.getKey();
        if (count != 1 || id == null || id.longValue() <= 0) {
            throw new IllegalStateException("Wallet creation did not return a generated ID");
        }
        return id.longValue();
    }

    public int updateWallet(
            long walletId,
            long userId,
            String name,
            String kind,
            long openingBalance,
            String iconKey,
            boolean defaultWallet
    ) {
        return jdbcTemplate.update("""
                UPDATE wallets
                SET name = ?,
                    kind = ?,
                    opening_balance = ?,
                    icon_key = ?,
                    is_default = ?
                WHERE wallet_id = ? AND user_id = ?
                """, name, kind, openingBalance, iconKey, defaultWallet ? 1 : 0, walletId, userId);
    }

    public int updateArchiveState(long walletId, long userId, boolean active, boolean defaultWallet) {
        return jdbcTemplate.update("""
                UPDATE wallets
                SET is_active = ?,
                    is_default = ?
                WHERE wallet_id = ? AND user_id = ?
                """, active ? 1 : 0, defaultWallet ? 1 : 0, walletId, userId);
    }

    private static WalletRow mapRow(ResultSet rs) throws SQLException {
        return new WalletRow(
                rs.getLong("wallet_id"),
                rs.getLong("user_id"),
                rs.getString("client_uuid"),
                rs.getString("name"),
                rs.getString("kind"),
                rs.getLong("opening_balance"),
                rs.getString("icon_key"),
                rs.getBoolean("is_default"),
                rs.getBoolean("is_active"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at"))
        );
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
