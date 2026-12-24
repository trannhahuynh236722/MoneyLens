package com.moneylens.backend.auth.passwordreset;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

@Repository
public class PasswordResetRepository {

    private final JdbcTemplate jdbcTemplate;

    private static final RowMapper<PasswordResetEntity> ROW_MAPPER = (rs, rowNum) -> {
        Timestamp consumedTs = rs.getTimestamp("consumed_at");
        long userIdVal = rs.getLong("user_id");
        Long userId = rs.wasNull() ? null : userIdVal;
        return new PasswordResetEntity(
                rs.getString("reset_id"),
                userId,
                rs.getString("email"),
                rs.getBytes("otp_hash"),
                rs.getString("purpose"),
                rs.getString("status"),
                rs.getInt("attempt_count"),
                rs.getInt("max_attempts"),
                rs.getInt("resend_count"),
                rs.getInt("max_resends"),
                rs.getBytes("reset_token_hash"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant(),
                rs.getTimestamp("cooldown_until").toInstant(),
                consumedTs != null ? consumedTs.toInstant() : null
        );
    };

    public PasswordResetRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void insert(PasswordResetEntity entity) {
        String sql = """
            INSERT INTO password_resets
            (reset_id, user_id, email, otp_hash, purpose, status,
             attempt_count, max_attempts, resend_count, max_resends, reset_token_hash,
             created_at, expires_at, cooldown_until, consumed_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
        jdbcTemplate.update(sql,
                entity.resetId(),
                entity.userId(),
                entity.email(),
                entity.otpHash(),
                entity.purpose(),
                entity.status(),
                entity.attemptCount(),
                entity.maxAttempts(),
                entity.resendCount(),
                entity.maxResends(),
                entity.resetTokenHash(),
                Timestamp.from(entity.createdAt()),
                Timestamp.from(entity.expiresAt()),
                Timestamp.from(entity.cooldownUntil()),
                entity.consumedAt() != null ? Timestamp.from(entity.consumedAt()) : null
        );
    }

    public Optional<PasswordResetEntity> findById(String resetId) {
        String sql = "SELECT * FROM password_resets WHERE reset_id = ?";
        return jdbcTemplate.query(sql, ROW_MAPPER, resetId).stream().findFirst();
    }

    public void expirePendingByEmail(String email) {
        String sql = "UPDATE password_resets SET status = 'EXPIRED' WHERE email = ? AND status IN ('PENDING', 'VERIFIED')";
        jdbcTemplate.update(sql, email);
    }

    public record FailedAttemptResult(boolean found, int attemptCount, int maxAttempts, boolean locked) {}

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public FailedAttemptResult recordFailedAttemptAtomic(String resetId) {
        Instant now = Instant.now();
        String sql = """
            UPDATE password_resets
            SET status = CASE WHEN attempt_count + 1 >= max_attempts THEN 'LOCKED' ELSE 'PENDING' END,
                attempt_count = attempt_count + 1
            WHERE reset_id = ? AND status = 'PENDING' AND expires_at > ?
            """;
        int rows = jdbcTemplate.update(sql, resetId, Timestamp.from(now));
        if (rows == 0) {
            return jdbcTemplate.query(
                    "SELECT attempt_count, max_attempts, status FROM password_resets WHERE reset_id = ?",
                    rs -> rs.next()
                            ? new FailedAttemptResult(true, rs.getInt(1), rs.getInt(2), "LOCKED".equals(rs.getString(3)))
                            : new FailedAttemptResult(false, 0, 0, true),
                    resetId
            );
        }
        return jdbcTemplate.queryForObject(
                "SELECT attempt_count, max_attempts, status FROM password_resets WHERE reset_id = ?",
                (rs, rowNum) -> new FailedAttemptResult(
                        true,
                        rs.getInt("attempt_count"),
                        rs.getInt("max_attempts"),
                        "LOCKED".equals(rs.getString("status"))
                ),
                resetId
        );
    }

    public boolean markVerifiedAtomic(String resetId, byte[] resetTokenHash) {
        Instant now = Instant.now();
        String sql = """
            UPDATE password_resets
            SET status = 'VERIFIED',
                reset_token_hash = ?,
                attempt_count = 0
            WHERE reset_id = ?
              AND status = 'PENDING'
              AND expires_at > ?
              AND attempt_count < max_attempts
            """;
        int updated = jdbcTemplate.update(sql,
                resetTokenHash,
                resetId,
                Timestamp.from(now)
        );
        return updated > 0;
    }

    public boolean consumeAtomic(String resetId, byte[] resetTokenHash) {
        Instant now = Instant.now();
        String sql = """
            UPDATE password_resets
            SET status = 'CONSUMED',
                consumed_at = ?
            WHERE reset_id = ?
              AND status = 'VERIFIED'
              AND reset_token_hash = ?
              AND consumed_at IS NULL
              AND expires_at > ?
            """;
        int updated = jdbcTemplate.update(sql,
                Timestamp.from(now),
                resetId,
                resetTokenHash,
                Timestamp.from(now)
        );
        return updated > 0;
    }

    public boolean updateOtpForResend(String resetId, byte[] newOtpHash, Instant cooldownUntil, Instant expiresAt) {
        Instant now = Instant.now();
        String sql = """
            UPDATE password_resets
            SET otp_hash = ?,
                resend_count = resend_count + 1,
                attempt_count = 0,
                cooldown_until = ?,
                expires_at = ?
            WHERE reset_id = ?
              AND status = 'PENDING'
              AND expires_at > ?
              AND cooldown_until <= ?
              AND resend_count < max_resends
            """;
        int updated = jdbcTemplate.update(sql,
                newOtpHash,
                Timestamp.from(cooldownUntil),
                Timestamp.from(expiresAt),
                resetId,
                Timestamp.from(now),
                Timestamp.from(now)
        );
        return updated > 0;
    }
}
