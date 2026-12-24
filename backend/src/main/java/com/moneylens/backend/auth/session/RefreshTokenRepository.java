package com.moneylens.backend.auth.session;

import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/** Stores only a digest; token creation is conditional on the active session and user. */
public final class RefreshTokenRepository {
    private final JdbcTemplate jdbc;
    public record Token(long id, long userId, long generation, Instant expiresAt) {}
    public RefreshTokenRepository(JdbcTemplate jdbc) { this.jdbc = java.util.Objects.requireNonNull(jdbc); }
    public boolean create(byte[] sessionId, long generation, String token, Instant now, Instant expires) {
        SessionRepository.id(sessionId);
        byte[] digest = SessionSecrets.digest(token);
        return jdbc.update("""
            INSERT INTO auth_refresh_tokens(session_id,generation,token_hash,created_at,expires_at)
            SELECT s.session_id,?,?,?,? FROM auth_sessions s JOIN users u ON u.user_id=s.user_id
            WHERE s.session_id=? AND u.account_status='ACTIVE' AND s.auth_version=u.auth_version
              AND s.revoked_at IS NULL AND s.created_at<=? AND s.expires_at>? AND s.absolute_expires_at>?
              AND s.current_generation=? AND ? > ? AND ? <= s.expires_at AND ? <= s.absolute_expires_at
            """, generation, digest, SessionRepository.utc(now), SessionRepository.utc(expires), sessionId,
            SessionRepository.utc(now), SessionRepository.utc(now), SessionRepository.utc(now), generation,
            SessionRepository.utc(expires), SessionRepository.utc(now), SessionRepository.utc(expires),
            SessionRepository.utc(expires)) == 1;
    }
    public Optional<Token> findActive(String token, Instant now) {
        byte[] digest = SessionSecrets.digest(token);
        return jdbc.query("""
            SELECT t.refresh_token_id,s.user_id,t.generation,t.expires_at
            FROM auth_refresh_tokens t JOIN auth_sessions s ON s.session_id=t.session_id
            JOIN users u ON u.user_id=s.user_id
            WHERE t.token_hash=? AND t.used_at IS NULL AND t.generation=s.current_generation
              AND t.created_at<=? AND t.expires_at>? AND s.created_at<=? AND s.revoked_at IS NULL
              AND s.expires_at>? AND s.absolute_expires_at>?
              AND u.account_status='ACTIVE' AND s.auth_version=u.auth_version
            """, (rs,n) -> new Token(rs.getLong("refresh_token_id"), rs.getLong("user_id"),
                rs.getLong("generation"), SessionRepository.instant(rs,"expires_at")),
            digest, SessionRepository.utc(now), SessionRepository.utc(now), SessionRepository.utc(now),
            SessionRepository.utc(now), SessionRepository.utc(now)).stream().findFirst();
    }
}
