package com.moneylens.backend.auth.otp;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

@Repository
public class PendingRegistrationRepository {

    private final JdbcTemplate jdbcTemplate;

    private static final RowMapper<PendingRegistration> ROW_MAPPER = (rs, rowNum) -> {
        Timestamp consumedTs = rs.getTimestamp("consumed_at");
        return new PendingRegistration(
                rs.getString("registration_id"),
                rs.getString("email"),
                rs.getString("full_name"),
                rs.getString("password_hash"),
                rs.getBytes("otp_hash"),
                rs.getString("purpose"),
                rs.getString("status"),
                rs.getInt("attempt_count"),
                rs.getInt("max_attempts"),
                rs.getInt("resend_count"),
                rs.getInt("max_resends"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant(),
                rs.getTimestamp("cooldown_until").toInstant(),
                consumedTs != null ? consumedTs.toInstant() : null
        );
    };

    public PendingRegistrationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void insert(PendingRegistration reg) {
        String sql = """
            INSERT INTO pending_registrations
            (registration_id, email, full_name, password_hash, otp_hash, purpose, status,
             attempt_count, max_attempts, resend_count, max_resends, created_at, expires_at,
             cooldown_until, consumed_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
        jdbcTemplate.update(sql,
                reg.registrationId(),
                reg.email(),
                reg.fullName(),
                reg.passwordHash(),
                reg.otpHash(),
                reg.purpose(),
                reg.status(),
                reg.attemptCount(),
                reg.maxAttempts(),
                reg.resendCount(),
                reg.maxResends(),
                Timestamp.from(reg.createdAt()),
                Timestamp.from(reg.expiresAt()),
                Timestamp.from(reg.cooldownUntil()),
                reg.consumedAt() != null ? Timestamp.from(reg.consumedAt()) : null
        );
    }

    public Optional<PendingRegistration> findById(String registrationId) {
        String sql = "SELECT * FROM pending_registrations WHERE registration_id = ?";
        return jdbcTemplate.query(sql, ROW_MAPPER, registrationId).stream().findFirst();
    }

    public void expirePendingByEmail(String email) {
        String sql = "UPDATE pending_registrations SET status = 'EXPIRED' WHERE email = ? AND status = 'PENDING'";
        jdbcTemplate.update(sql, email);
    }

    public record FailedAttemptResult(boolean found, int attemptCount, int maxAttempts, boolean locked) {}

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public FailedAttemptResult recordFailedAttemptAtomic(String registrationId) {
        String sql = """
            UPDATE pending_registrations
            SET status = CASE WHEN attempt_count + 1 >= max_attempts THEN 'LOCKED' ELSE 'PENDING' END,
                attempt_count = attempt_count + 1
            WHERE registration_id = ? AND status = 'PENDING'
            """;
        int rows = jdbcTemplate.update(sql, registrationId);
        if (rows == 0) {
            return jdbcTemplate.query(
                    "SELECT attempt_count, max_attempts, status FROM pending_registrations WHERE registration_id = ?",
                    rs -> rs.next()
                            ? new FailedAttemptResult(true, rs.getInt(1), rs.getInt(2), "LOCKED".equals(rs.getString(3)))
                            : new FailedAttemptResult(false, 0, 0, true),
                    registrationId
            );
        }
        return jdbcTemplate.queryForObject(
                "SELECT attempt_count, max_attempts, status FROM pending_registrations WHERE registration_id = ?",
                (rs, rowNum) -> new FailedAttemptResult(
                        true,
                        rs.getInt("attempt_count"),
                        rs.getInt("max_attempts"),
                        "LOCKED".equals(rs.getString("status"))
                ),
                registrationId
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailedAttempt(String registrationId, int newAttemptCount, boolean lock) {
        String sql = """
            UPDATE pending_registrations
            SET attempt_count = ?, status = ?
            WHERE registration_id = ? AND status = 'PENDING'
            """;
        jdbcTemplate.update(sql, newAttemptCount, lock ? "LOCKED" : "PENDING", registrationId);
    }

    public void updateForResend(String registrationId, byte[] newOtpHash, Instant newExpiresAt, Instant newCooldownUntil, int newResendCount) {
        String sql = """
            UPDATE pending_registrations
            SET otp_hash = ?, expires_at = ?, cooldown_until = ?, resend_count = ?, attempt_count = 0
            WHERE registration_id = ? AND status = 'PENDING'
            """;
        jdbcTemplate.update(sql,
                newOtpHash,
                Timestamp.from(newExpiresAt),
                Timestamp.from(newCooldownUntil),
                newResendCount,
                registrationId
        );
    }

    public boolean updateForResendAtomic(String registrationId, byte[] newOtpHash, Instant newExpiresAt, Instant newCooldownUntil, int currentResendCount) {
        String sql = """
            UPDATE pending_registrations
            SET otp_hash = ?, expires_at = ?, cooldown_until = ?, resend_count = resend_count + 1, attempt_count = 0
            WHERE registration_id = ?
              AND status = 'PENDING'
              AND resend_count = ?
              AND resend_count < max_resends
              AND cooldown_until <= ?
              AND expires_at > ?
            """;
        Instant now = Instant.now();
        int rows = jdbcTemplate.update(sql,
                newOtpHash,
                Timestamp.from(newExpiresAt),
                Timestamp.from(newCooldownUntil),
                registrationId,
                currentResendCount,
                Timestamp.from(now),
                Timestamp.from(now)
        );
        return rows == 1;
    }

    public boolean consumeAtomic(String registrationId) {
        Instant now = Instant.now();
        String sql = """
            UPDATE pending_registrations
            SET status = 'CONSUMED', consumed_at = ?
            WHERE registration_id = ?
              AND status = 'PENDING'
              AND expires_at > ?
              AND attempt_count < max_attempts
            """;
        int rows = jdbcTemplate.update(sql, Timestamp.from(now), registrationId, Timestamp.from(now));
        return rows == 1;
    }
}
