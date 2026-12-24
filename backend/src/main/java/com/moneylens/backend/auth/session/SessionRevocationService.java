package com.moneylens.backend.auth.session;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Revocation operations, currently not exposed by an endpoint. */
public final class SessionRevocationService {
    private record Reference(long userId, byte[] sessionId) {}
    private record User(String status, long version) {}
    private record Session(long version, long generation, Instant created, Instant expires,
                           Instant absolute, Instant revoked) {}
    private record Token(long generation, Instant created, Instant expires, Instant used) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public SessionRevocationService(JdbcTemplate jdbc, PlatformTransactionManager manager, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.transactions = new TransactionTemplate(Objects.requireNonNull(manager));
        this.clock = Objects.requireNonNull(clock);
    }

    /** A valid current refresh token is required. A stale or used token cannot revoke a session. */
    public boolean revokeCurrent(String raw) {
        final byte[] hash;
        try { hash = SessionSecrets.digest(raw); }
        catch (IllegalArgumentException invalid) { return false; }
        return Boolean.TRUE.equals(transactions.execute(tx -> {
            var refs = jdbc.query("""
                SELECT s.user_id,t.session_id FROM auth_refresh_tokens t
                JOIN auth_sessions s ON s.session_id=t.session_id WHERE t.token_hash=?
                """, (rs,n) -> new Reference(rs.getLong(1),rs.getBytes(2)), hash);
            if (refs.isEmpty()) return false;
            var ref = refs.getFirst();
            var users = jdbc.query("SELECT account_status,auth_version FROM users WHERE user_id=? FOR UPDATE",
                    (rs,n) -> new User(rs.getString(1),rs.getLong(2)), ref.userId());
            if (users.isEmpty()) return false;
            var sessions = jdbc.query("""
                SELECT auth_version,current_generation,created_at,expires_at,absolute_expires_at,revoked_at
                FROM auth_sessions WHERE session_id=? AND user_id=? FOR UPDATE
                """, (rs,n) -> new Session(rs.getLong(1),rs.getLong(2),
                    SessionRepository.instant(rs,"created_at"),SessionRepository.instant(rs,"expires_at"),
                    SessionRepository.instant(rs,"absolute_expires_at"),SessionRepository.instant(rs,"revoked_at")),
                    ref.sessionId(),ref.userId());
            if (sessions.isEmpty()) return false;
            var tokens = jdbc.query("""
                SELECT generation,created_at,expires_at,used_at FROM auth_refresh_tokens
                WHERE token_hash=? AND session_id=? FOR UPDATE
                """, (rs,n) -> new Token(rs.getLong(1),SessionRepository.instant(rs,"created_at"),
                    SessionRepository.instant(rs,"expires_at"),SessionRepository.instant(rs,"used_at")),
                    hash,ref.sessionId());
            if (tokens.isEmpty()) return false;
            var user=users.getFirst(); var session=sessions.getFirst(); var token=tokens.getFirst();
            Instant now=clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            if (!"ACTIVE".equals(user.status()) || user.version()!=session.version() || session.revoked()!=null
                    || now.isBefore(session.created()) || !now.isBefore(session.expires())
                    || !now.isBefore(session.absolute()) || now.isBefore(token.created())
                    || !now.isBefore(token.expires()) || token.used()!=null
                    || token.generation()!=session.generation()) return false;
            return jdbc.update("UPDATE auth_sessions SET revoked_at=? WHERE session_id=? AND revoked_at IS NULL",
                    SessionRepository.utc(now),ref.sessionId()) == 1;
        }));
    }

    /** Authenticated user and session are rechecked under lock to avoid stale-principal races. */
    public boolean revokeAll(long userId, byte[] sessionId, long version) {
        SessionRepository.id(sessionId);
        return Boolean.TRUE.equals(transactions.execute(tx -> {
            var users=jdbc.query("SELECT account_status,auth_version FROM users WHERE user_id=? FOR UPDATE",
                    (rs,n)->new User(rs.getString(1),rs.getLong(2)),userId);
            if (users.isEmpty()) return false;
            var sessions=jdbc.query("""
                SELECT auth_version,current_generation,created_at,expires_at,absolute_expires_at,revoked_at
                FROM auth_sessions WHERE session_id=? AND user_id=? FOR UPDATE
                """, (rs,n)->new Session(rs.getLong(1),rs.getLong(2),
                    SessionRepository.instant(rs,"created_at"),SessionRepository.instant(rs,"expires_at"),
                    SessionRepository.instant(rs,"absolute_expires_at"),SessionRepository.instant(rs,"revoked_at")),
                    sessionId,userId);
            if (sessions.isEmpty()) return false;
            var user=users.getFirst(); var session=sessions.getFirst();
            Instant now=clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            if (!"ACTIVE".equals(user.status()) || user.version()!=version || session.version()!=version
                    || version == Long.MAX_VALUE || session.revoked()!=null || now.isBefore(session.created())
                    || !now.isBefore(session.expires()) || !now.isBefore(session.absolute())) return false;
            if(jdbc.update("UPDATE users SET auth_version=? WHERE user_id=? AND auth_version=?",
                    version+1,userId,version)!=1) throw new IllegalStateException("Account version conflict");
            jdbc.update("UPDATE auth_sessions SET revoked_at=? WHERE user_id=? AND revoked_at IS NULL",
                    SessionRepository.utc(now),userId);
            return true;
        }));
    }
}
