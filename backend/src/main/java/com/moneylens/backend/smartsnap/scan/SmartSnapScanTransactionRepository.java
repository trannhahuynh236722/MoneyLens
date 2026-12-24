package com.moneylens.backend.smartsnap.scan;

import java.math.BigDecimal;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class SmartSnapScanTransactionRepository {

    private final JdbcTemplate jdbcTemplate;

    public SmartSnapScanTransactionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record UserAccountRow(long userId, String accountStatus) {
        public boolean isActive() {
            return "ACTIVE".equals(accountStatus);
        }
    }

    public record WalletOwnerRow(long walletId, long userId, boolean active) {}

    public record CategoryRow(long categoryId, String type, boolean active) {}

    public record SnapRow(long snapId, long userId, String clientUuid, String status) {}

    public record IdempotencyRecord(
            long idempotencyId,
            String requestFingerprint,
            long snapId,
            long transactionId,
            int responseStatus,
            String responseBody
    ) {}

    public record SnapLinkRecord(long snapId, long transactionId, String clientUuid) {}

    /** Global Finance & Smart Snap lock root: always lock users(user_id) FOR UPDATE first. */
    public Optional<UserAccountRow> lockUserForUpdate(long userId) {
        return jdbcTemplate.query("""
                SELECT user_id, account_status
                FROM users
                WHERE user_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> new UserAccountRow(
                rs.getLong("user_id"),
                rs.getString("account_status")
        ), userId).stream().findFirst();
    }

    public Optional<IdempotencyRecord> findIdempotencyRecord(long userId, String idempotencyKey) {
        return jdbcTemplate.query("""
                SELECT idempotency_id, request_fingerprint, snap_id, transaction_id, response_status, response_body
                FROM smart_snap_scan_confirm_idempotency
                WHERE user_id = ? AND idempotency_key = ?
                """, (rs, rowNum) -> new IdempotencyRecord(
                rs.getLong("idempotency_id"),
                rs.getString("request_fingerprint"),
                rs.getLong("snap_id"),
                rs.getLong("transaction_id"),
                rs.getInt("response_status"),
                rs.getString("response_body")
        ), userId, idempotencyKey).stream().findFirst();
    }

    public Optional<SnapLinkRecord> findLinkByUserAndClientUuid(long userId, String clientUuid) {
        return jdbcTemplate.query("""
                SELECT snap_id, transaction_id, client_uuid
                FROM smart_snap_transaction_links
                WHERE user_id = ? AND client_uuid = ?
                """, (rs, rowNum) -> new SnapLinkRecord(
                rs.getLong("snap_id"),
                rs.getLong("transaction_id"),
                rs.getString("client_uuid")
        ), userId, clientUuid).stream().findFirst();
    }

    public Optional<SnapLinkRecord> findLinkBySnapId(long snapId) {
        return jdbcTemplate.query("""
                SELECT snap_id, transaction_id, client_uuid
                FROM smart_snap_transaction_links
                WHERE snap_id = ?
                """, (rs, rowNum) -> new SnapLinkRecord(
                rs.getLong("snap_id"),
                rs.getLong("transaction_id"),
                rs.getString("client_uuid")
        ), snapId).stream().findFirst();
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

    public Optional<CategoryRow> findVisibleCategoryForUpdate(long categoryId, long userId) {
        return jdbcTemplate.query("""
                SELECT category_id, type, is_active
                FROM categories
                WHERE category_id = ? AND (user_id = ? OR user_id IS NULL)
                FOR UPDATE
                """, (rs, rowNum) -> new CategoryRow(
                rs.getLong("category_id"),
                rs.getString("type"),
                rs.getBoolean("is_active")
        ), categoryId, userId).stream().findFirst();
    }

    public Optional<SnapRow> findSnapByIdForUpdate(long snapId) {
        return jdbcTemplate.query("""
                SELECT snap_id, user_id, client_uuid, status
                FROM snaps
                WHERE snap_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> new SnapRow(
                rs.getLong("snap_id"),
                rs.getLong("user_id"),
                rs.getString("client_uuid"),
                rs.getString("status")
        ), snapId).stream().findFirst();
    }

    public Optional<SnapRow> findSnapByUserAndClientUuid(long userId, String clientUuid) {
        return jdbcTemplate.query("""
                SELECT snap_id, user_id, client_uuid, status
                FROM snaps
                WHERE user_id = ? AND client_uuid = ?
                FOR UPDATE
                """, (rs, rowNum) -> new SnapRow(
                rs.getLong("snap_id"),
                rs.getLong("user_id"),
                rs.getString("client_uuid"),
                rs.getString("status")
        ), userId, clientUuid).stream().findFirst();
    }

    /**
     * Truthful metadata-only Snap creation matching production moneylens_db.snaps:
     * image_url stays NULL, scan_type is explicitly populated, initial status is PENDING.
     */
    public long insertMetadataOnlySnap(long userId, String clientUuid, SmartSnapScanSourceType sourceType) {
        String sql = """
                INSERT INTO snaps (user_id, image_url, scan_type, status, client_uuid, image_storage_mode)
                VALUES (?, NULL, ?, 'PENDING', ?, 'METADATA_ONLY')
                """;
        var keys = new GeneratedKeyHolder();
        int count = jdbcTemplate.update(connection -> {
            var ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setString(2, sourceType.toSnapScanType());
            ps.setString(3, clientUuid);
            return ps;
        }, keys);
        Number id = keys.getKey();
        if (count != 1 || id == null || id.longValue() <= 0) {
            throw new IllegalStateException("Snap creation did not return a generated ID");
        }
        return id.longValue();
    }

    /**
     * Marks a non-deleted user-owned Snap as CONFIRMED with UTC confirmed_at timestamp
     * inside the same ACID confirmation transaction.
     */
    public int markSnapConfirmed(long snapId, long userId, String clientUuid, SmartSnapScanSourceType sourceType) {
        return jdbcTemplate.update("""
                UPDATE snaps
                SET client_uuid = COALESCE(client_uuid, ?),
                    scan_type = ?,
                    status = 'CONFIRMED',
                    confirmed_at = UTC_TIMESTAMP()
                WHERE snap_id = ? AND user_id = ? AND status <> 'DELETED'
                """, clientUuid, sourceType.toSnapScanType(), snapId, userId);
    }

    public long insertScanExpenseTransaction(
            long userId,
            long categoryId,
            long snapId,
            SmartSnapScanSourceType sourceType,
            String title,
            BigDecimal amount,
            String merchantName,
            LocalDateTime transactionDate,
            String note
    ) {
        String sql = """
                INSERT INTO transactions
                    (user_id, category_id, source_snap_id, transaction_type, title, amount,
                     merchant_name, transaction_date, note, source_type, deleted_at)
                VALUES (?, ?, ?, 'EXPENSE', ?, ?, ?, ?, ?, ?, NULL)
                """;
        var keys = new GeneratedKeyHolder();
        int count = jdbcTemplate.update(connection -> {
            var ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setLong(2, categoryId);
            ps.setLong(3, snapId);
            ps.setString(4, title);
            ps.setBigDecimal(5, amount);
            if (merchantName == null) {
                ps.setNull(6, Types.VARCHAR);
            } else {
                ps.setString(6, merchantName);
            }
            ps.setObject(7, transactionDate);
            if (note == null) {
                ps.setNull(8, Types.LONGVARCHAR);
            } else {
                ps.setString(8, note);
            }
            ps.setString(9, sourceType.name());
            return ps;
        }, keys);
        Number id = keys.getKey();
        if (count != 1 || id == null || id.longValue() <= 0) {
            throw new IllegalStateException("Scan transaction creation did not return a generated ID");
        }
        return id.longValue();
    }

    public void insertSnapTransactionLink(
            long snapId,
            long transactionId,
            long userId,
            String clientUuid,
            SmartSnapScanSourceType sourceType
    ) {
        int count = jdbcTemplate.update("""
                INSERT INTO smart_snap_transaction_links
                    (snap_id, transaction_id, user_id, client_uuid, source_type, confirmed_at)
                VALUES (?, ?, ?, ?, ?, UTC_TIMESTAMP())
                """, snapId, transactionId, userId, clientUuid, sourceType.name());
        if (count != 1) {
            throw new IllegalStateException("Failed to insert smart_snap_transaction_links row");
        }
    }

    public void insertIdempotencyRecord(
            long userId,
            String idempotencyKey,
            String clientUuid,
            String requestFingerprint,
            long snapId,
            long transactionId,
            String responseBody
    ) {
        int count = jdbcTemplate.update("""
                INSERT INTO smart_snap_scan_confirm_idempotency
                    (user_id, idempotency_key, client_uuid, fingerprint_version, request_fingerprint,
                     snap_id, transaction_id, response_status, response_body, completed_at)
                VALUES (?, ?, ?, 1, ?, ?, ?, 201, ?, UTC_TIMESTAMP())
                """, userId, idempotencyKey, clientUuid, requestFingerprint, snapId, transactionId, responseBody);
        if (count != 1) {
            throw new IllegalStateException("Failed to insert scan confirmation idempotency record");
        }
    }
}
