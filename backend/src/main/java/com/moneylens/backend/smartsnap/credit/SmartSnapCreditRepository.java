package com.moneylens.backend.smartsnap.credit;

import com.moneylens.backend.smartsnap.credit.dto.CreditLedgerEntryResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class SmartSnapCreditRepository {

    public static final String LIFETIME_GRANT_KEY = "LIFETIME_FREE_10";
    public static final int INITIAL_GRANT_CREDITS = 10;

    private final JdbcTemplate jdbcTemplate;

    public SmartSnapCreditRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record UserAccountStatus(long userId, String accountStatus) {
        public boolean isEligible() {
            return "ACTIVE".equals(accountStatus);
        }
    }

    public record GrantRecord(long grantId, long userId, String grantKey, int creditsGranted) {}

    public record BalanceSnapshot(int lifetimeGranted, int remainingCredits, int reservedCredits, int usedCredits) {}

    public record AnalysisRequestRecord(
            long requestId,
            long userId,
            String idempotencyKey,
            String requestFingerprint,
            SmartSnapAnalysisMode analysisMode,
            SmartSnapRequestStatus status,
            String leaseToken,
            boolean leaseExpiredByDbClock,
            String resultJson,
            boolean resultPurged,
            String failureCode
    ) {}

    public record ExpiredCandidate(long requestId, long userId) {}

    public Optional<UserAccountStatus> findUserStatusReadOnly(long userId) {
        return jdbcTemplate.query("""
                SELECT user_id, account_status
                FROM users
                WHERE user_id = ?
                """, (rs, rowNum) -> new UserAccountStatus(
                rs.getLong("user_id"),
                rs.getString("account_status")
        ), userId).stream().findFirst();
    }

    /** Always acquire users(user_id) X lock first to guarantee consistent locking order. */
    public Optional<UserAccountStatus> lockUserForUpdate(long userId) {
        return jdbcTemplate.query("""
                SELECT user_id, account_status
                FROM users
                WHERE user_id = ?
                FOR UPDATE
                """, (rs, rowNum) -> new UserAccountStatus(
                rs.getLong("user_id"),
                rs.getString("account_status")
        ), userId).stream().findFirst();
    }

    public void ensureTablesExist() {
        try {
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS smart_snap_entitlement_grants (
                        grant_id BIGINT NOT NULL AUTO_INCREMENT,
                        user_id BIGINT NOT NULL,
                        grant_type VARCHAR(30) NOT NULL,
                        grant_key VARCHAR(64) NOT NULL,
                        credits_granted INT NOT NULL,
                        granted_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP(),
                        PRIMARY KEY (grant_id),
                        UNIQUE KEY uq_ss_grant_user_key (user_id, grant_key)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
                    """);
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS smart_snap_analysis_requests (
                        request_id BIGINT NOT NULL AUTO_INCREMENT,
                        user_id BIGINT NOT NULL,
                        idempotency_key CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        request_fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        analysis_mode VARCHAR(40) NOT NULL DEFAULT 'DEEP_OBJECT',
                        status VARCHAR(30) NOT NULL,
                        lease_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        lease_expires_at DATETIME NOT NULL,
                        provider VARCHAR(40) NOT NULL DEFAULT 'GEMINI',
                        model_name VARCHAR(100) DEFAULT NULL,
                        result_json LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
                        result_purged_at DATETIME DEFAULT NULL,
                        failure_code VARCHAR(64) DEFAULT NULL,
                        created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP(),
                        completed_at DATETIME DEFAULT NULL,
                        PRIMARY KEY (request_id),
                        UNIQUE KEY uq_ss_req_user_idem (user_id, idempotency_key)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
                    """);
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS smart_snap_credit_ledger (
                        ledger_id BIGINT NOT NULL AUTO_INCREMENT,
                        user_id BIGINT NOT NULL,
                        entry_type VARCHAR(30) NOT NULL,
                        delta INT NOT NULL,
                        request_id BIGINT DEFAULT NULL,
                        grant_id BIGINT DEFAULT NULL,
                        created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP(),
                        PRIMARY KEY (ledger_id)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
                    """);
        } catch (Exception ignored) {}
    }

    public Optional<GrantRecord> findLifetimeGrant(long userId) {
        try {
            return jdbcTemplate.query("""
                    SELECT grant_id, user_id, grant_key, credits_granted
                    FROM smart_snap_entitlement_grants
                    WHERE user_id = ?
                    """, (rs, rowNum) -> new GrantRecord(
                    rs.getLong("grant_id"),
                    rs.getLong("user_id"),
                    rs.getString("grant_key"),
                    rs.getInt("credits_granted")
            ), userId).stream().findFirst();
        } catch (org.springframework.dao.DataAccessException ex) {
            ensureTablesExist();
            return Optional.empty();
        }
    }

    public long insertLifetimeGrant(long userId, String grantType) {
        String sql = """
                INSERT INTO smart_snap_entitlement_grants
                    (user_id, grant_type, grant_key, credits_granted)
                VALUES (?, ?, ?, ?)
                """;
        var keys = new GeneratedKeyHolder();
        int count = jdbcTemplate.update(connection -> {
            var ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setString(2, grantType);
            ps.setString(3, LIFETIME_GRANT_KEY);
            ps.setInt(4, INITIAL_GRANT_CREDITS);
            return ps;
        }, keys);
        Number key = keys.getKey();
        if (count != 1 || key == null || key.longValue() <= 0) {
            throw new IllegalStateException("Grant insert did not return a generated ID");
        }
        return key.longValue();
    }

    public boolean existsGrantLedgerEntry(long userId, long grantId) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM smart_snap_credit_ledger
                WHERE user_id = ? AND grant_id = ? AND entry_type = 'GRANT'
                """, Integer.class, userId, grantId);
        return count != null && count == 1;
    }

    public void insertGrantLedgerEntry(long userId, long grantId) {
        int count = jdbcTemplate.update("""
                INSERT INTO smart_snap_credit_ledger
                    (user_id, entry_type, delta, request_id, grant_id)
                VALUES (?, 'GRANT', ?, NULL, ?)
                """, userId, INITIAL_GRANT_CREDITS, grantId);
        if (count != 1) {
            throw new IllegalStateException("Failed to insert GRANT ledger entry");
        }
    }

    /**
     * Reads current ledger aggregates. Call under users(user_id) FOR UPDATE during write transactions
     * so InnoDB locking reads prevent stale-snapshot overspending.
     */
    public BalanceSnapshot readBalanceSnapshot(long userId) {
        try {
            return jdbcTemplate.queryForObject("""
                    SELECT
                        COALESCE(SUM(CASE WHEN entry_type = 'GRANT' THEN delta ELSE 0 END), 0) AS lifetime_granted,
                        COALESCE(SUM(delta), 0) AS remaining_credits,
                        COALESCE(SUM(CASE WHEN entry_type = 'COMMIT' THEN 1 ELSE 0 END), 0) AS used_credits,
                        COALESCE(SUM(CASE WHEN entry_type = 'RESERVE' THEN 1 ELSE 0 END), 0)
                            - COALESCE(SUM(CASE WHEN entry_type IN ('COMMIT', 'RELEASE') THEN 1 ELSE 0 END), 0) AS reserved_credits
                    FROM smart_snap_credit_ledger
                    WHERE user_id = ?
                    """, (rs, rowNum) -> new BalanceSnapshot(
                    rs.getInt("lifetime_granted"),
                    rs.getInt("remaining_credits"),
                    Math.max(0, rs.getInt("reserved_credits")),
                    rs.getInt("used_credits")
            ), userId);
        } catch (org.springframework.dao.DataAccessException ex) {
            ensureTablesExist();
            return new BalanceSnapshot(0, 0, 0, 0);
        }
    }

    public List<CreditLedgerEntryResponse> findLedgerHistory(long userId, int limitPlusOne) {
        return jdbcTemplate.query("""
                SELECT ledger_id, entry_type, delta, request_id, grant_id, created_at
                FROM smart_snap_credit_ledger
                WHERE user_id = ?
                ORDER BY ledger_id DESC
                LIMIT ?
                """, (rs, rowNum) -> {
            long reqId = rs.getLong("request_id");
            Long nullableReqId = rs.wasNull() ? null : reqId;
            long gId = rs.getLong("grant_id");
            Long nullableGrantId = rs.wasNull() ? null : gId;
            Timestamp ts = rs.getTimestamp("created_at");
            Instant created = ts != null ? ts.toInstant() : Instant.EPOCH;
            return new CreditLedgerEntryResponse(
                    rs.getLong("ledger_id"),
                    rs.getString("entry_type"),
                    rs.getInt("delta"),
                    nullableReqId,
                    nullableGrantId,
                    created
            );
        }, userId, limitPlusOne);
    }

    public Optional<AnalysisRequestRecord> findRequestByUserAndIdempotencyKeyForUpdate(long userId, String idempotencyKey) {
        return jdbcTemplate.query("""
                SELECT request_id, user_id, idempotency_key, request_fingerprint, analysis_mode,
                       status, lease_token, (lease_expires_at <= UTC_TIMESTAMP()) AS lease_expired,
                       result_json, (result_purged_at IS NOT NULL) AS result_purged, failure_code
                FROM smart_snap_analysis_requests
                WHERE user_id = ? AND idempotency_key = ?
                FOR UPDATE
                """, this::mapRequest, userId, idempotencyKey).stream().findFirst();
    }

    public Optional<AnalysisRequestRecord> findRequestByIdAndUserForUpdate(long requestId, long userId) {
        return jdbcTemplate.query("""
                SELECT request_id, user_id, idempotency_key, request_fingerprint, analysis_mode,
                       status, lease_token, (lease_expires_at <= UTC_TIMESTAMP()) AS lease_expired,
                       result_json, (result_purged_at IS NOT NULL) AS result_purged, failure_code
                FROM smart_snap_analysis_requests
                WHERE request_id = ? AND user_id = ?
                FOR UPDATE
                """, this::mapRequest, requestId, userId).stream().findFirst();
    }

    public long insertReservedRequest(
            long userId,
            String idempotencyKey,
            String requestFingerprint,
            SmartSnapAnalysisMode mode,
            String leaseToken,
            int leaseSeconds
    ) {
        String sql = """
                INSERT INTO smart_snap_analysis_requests
                    (user_id, idempotency_key, request_fingerprint, analysis_mode, status,
                     lease_token, lease_expires_at, provider)
                VALUES (?, ?, ?, ?, 'RESERVED', ?, DATE_ADD(UTC_TIMESTAMP(), INTERVAL ? SECOND), 'GEMINI')
                """;
        var keys = new GeneratedKeyHolder();
        int count = jdbcTemplate.update(connection -> {
            var ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setString(2, idempotencyKey);
            ps.setString(3, requestFingerprint);
            ps.setString(4, mode.name());
            ps.setString(5, leaseToken);
            ps.setInt(6, leaseSeconds);
            return ps;
        }, keys);
        Number key = keys.getKey();
        if (count != 1 || key == null || key.longValue() <= 0) {
            throw new IllegalStateException("Analysis request insert did not return a generated ID");
        }
        return key.longValue();
    }

    public void insertReserveLedgerEntry(long userId, long requestId) {
        int count = jdbcTemplate.update("""
                INSERT INTO smart_snap_credit_ledger
                    (user_id, entry_type, delta, request_id, grant_id)
                VALUES (?, 'RESERVE', -1, ?, NULL)
                """, userId, requestId);
        if (count != 1) {
            throw new IllegalStateException("Failed to insert RESERVE ledger entry");
        }
    }

    /**
     * Conditional success transition enforcing owner, RESERVED state, exact lease token,
     * AND non-expired lease according to MariaDB UTC_TIMESTAMP().
     */
    public int transitionReservedToSucceededIfLeaseValid(
            long requestId,
            long userId,
            String leaseToken,
            String modelName,
            String resultJson
    ) {
        return jdbcTemplate.update("""
                UPDATE smart_snap_analysis_requests
                SET status = 'SUCCEEDED',
                    model_name = ?,
                    result_json = ?,
                    failure_code = NULL,
                    completed_at = UTC_TIMESTAMP()
                WHERE request_id = ?
                  AND user_id = ?
                  AND status = 'RESERVED'
                  AND lease_token = ?
                  AND lease_expires_at > UTC_TIMESTAMP()
                """, modelName, resultJson, requestId, userId, leaseToken);
    }

    public int transitionReservedToFailureOrUnknown(
            long requestId,
            long userId,
            String leaseToken,
            SmartSnapRequestStatus targetStatus,
            String failureCode
    ) {
        if (targetStatus != SmartSnapRequestStatus.FAILED && targetStatus != SmartSnapRequestStatus.UNKNOWN_OUTCOME) {
            throw new IllegalArgumentException("Unsupported failure target status: " + targetStatus);
        }
        return jdbcTemplate.update("""
                UPDATE smart_snap_analysis_requests
                SET status = ?,
                    failure_code = ?,
                    completed_at = UTC_TIMESTAMP()
                WHERE request_id = ?
                  AND user_id = ?
                  AND status = 'RESERVED'
                  AND lease_token = ?
                """, targetStatus.name(), failureCode, requestId, userId, leaseToken);
    }

    public int transitionExpiredReservation(long requestId, long userId, String failureCode) {
        return jdbcTemplate.update("""
                UPDATE smart_snap_analysis_requests
                SET status = 'EXPIRED',
                    failure_code = ?,
                    completed_at = UTC_TIMESTAMP()
                WHERE request_id = ?
                  AND user_id = ?
                  AND status = 'RESERVED'
                  AND lease_expires_at <= UTC_TIMESTAMP()
                """, failureCode, requestId, userId);
    }

    public void insertCommitLedgerEntry(long userId, long requestId) {
        int count = jdbcTemplate.update("""
                INSERT INTO smart_snap_credit_ledger
                    (user_id, entry_type, delta, request_id, grant_id)
                VALUES (?, 'COMMIT', 0, ?, NULL)
                """, userId, requestId);
        if (count != 1) {
            throw new IllegalStateException("Failed to insert COMMIT ledger entry");
        }
    }

    public void insertReleaseLedgerEntry(long userId, long requestId) {
        int count = jdbcTemplate.update("""
                INSERT INTO smart_snap_credit_ledger
                    (user_id, entry_type, delta, request_id, grant_id)
                VALUES (?, 'RELEASE', 1, ?, NULL)
                """, userId, requestId);
        if (count != 1) {
            throw new IllegalStateException("Failed to insert RELEASE ledger entry");
        }
    }

    public List<ExpiredCandidate> findExpiredReservationCandidates(int batchSize) {
        return jdbcTemplate.query("""
                SELECT request_id, user_id
                FROM smart_snap_analysis_requests
                WHERE status = 'RESERVED'
                  AND lease_expires_at <= UTC_TIMESTAMP()
                ORDER BY lease_expires_at ASC, request_id ASC
                LIMIT ?
                """, (rs, rowNum) -> new ExpiredCandidate(
                rs.getLong("request_id"),
                rs.getLong("user_id")
        ), batchSize);
    }

    public int purgeResultPayload(long requestId, long userId) {
        return jdbcTemplate.update("""
                UPDATE smart_snap_analysis_requests
                SET result_json = NULL,
                    result_purged_at = UTC_TIMESTAMP()
                WHERE request_id = ?
                  AND user_id = ?
                  AND status = 'SUCCEEDED'
                  AND result_purged_at IS NULL
                """, requestId, userId);
    }

    private AnalysisRequestRecord mapRequest(ResultSet rs, int rowNum) throws SQLException {
        return new AnalysisRequestRecord(
                rs.getLong("request_id"),
                rs.getLong("user_id"),
                rs.getString("idempotency_key"),
                rs.getString("request_fingerprint"),
                SmartSnapAnalysisMode.valueOf(rs.getString("analysis_mode")),
                SmartSnapRequestStatus.valueOf(rs.getString("status")),
                rs.getString("lease_token"),
                rs.getBoolean("lease_expired"),
                rs.getString("result_json"),
                rs.getBoolean("result_purged"),
                rs.getString("failure_code")
        );
    }
}
