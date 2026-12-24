package com.moneylens.backend.auth.session;

import java.time.*;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/** Storage foundation only: explicitly constructed, not activated as a Spring bean. */
public final class SessionRepository {
    private final JdbcTemplate jdbc;
    public record Session(long userId, long authVersion, long generation, Instant createdAt,
                          Instant expiresAt, Instant absoluteExpiresAt, Instant revokedAt) {}
    public SessionRepository(JdbcTemplate jdbc) { this.jdbc = java.util.Objects.requireNonNull(jdbc); }
    static LocalDateTime utc(Instant value) { return LocalDateTime.ofInstant(value, ZoneOffset.UTC); }
    static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        LocalDateTime value = rs.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
    static void id(byte[] value) {
        if (value == null || value.length != 16) throw new IllegalArgumentException("Invalid session ID");
    }
    /** Single statement rejects inactive users and snapshots their current version atomically. */
    public boolean create(byte[] id, long userId, String deviceId, String deviceName,
                          Instant now, Instant expires, Instant absoluteExpires) {
        id(id);
        return jdbc.update("""
            INSERT INTO auth_sessions(session_id,user_id,auth_version,device_id,device_name,
                current_generation,created_at,expires_at,absolute_expires_at)
            SELECT ?,user_id,auth_version,?,?,0,?,?,? FROM users
            WHERE user_id=? AND account_status='ACTIVE'
            """, id, deviceId, deviceName, utc(now), utc(expires), utc(absoluteExpires), userId) == 1;
    }
    /** Active at the supplied UTC instant; callers must recheck inside their write transaction. */
    public Optional<Session> findActive(byte[] id, Instant now) {
        id(id);
        return jdbc.query("""
            SELECT s.user_id,s.auth_version,s.current_generation,s.created_at,s.expires_at,
                   s.absolute_expires_at,s.revoked_at
            FROM auth_sessions s JOIN users u ON u.user_id=s.user_id
            WHERE s.session_id=? AND u.account_status='ACTIVE' AND s.auth_version=u.auth_version
              AND s.revoked_at IS NULL AND s.created_at<=? AND s.expires_at>? AND s.absolute_expires_at>?
            """, (rs, n) -> new Session(rs.getLong("user_id"), rs.getLong("auth_version"),
                rs.getLong("current_generation"), instant(rs,"created_at"), instant(rs,"expires_at"),
                instant(rs,"absolute_expires_at"), instant(rs,"revoked_at")),
                id, utc(now), utc(now), utc(now)).stream().findFirst();
    }
}
