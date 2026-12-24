package com.moneylens.backend.auth.session;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Explicitly constructed storage service; no endpoint or production activation. */
public final class RefreshTokenRotationService {
    public enum Status { ROTATED, INVALID, REUSED }
    public static final class Result {
        private final Status status;
        private final String token;
        private final Instant expiresAt;
        private final long userId;
        private final long authVersion;
        private final byte[] sessionId;
        private final long refreshExpiresIn;
        private Result(Status status, String token, Instant expiresAt, long userId, long authVersion,
                byte[] sessionId, long refreshExpiresIn) {
            this.status=status; this.token=token; this.expiresAt=expiresAt;
            this.userId=userId; this.authVersion=authVersion;
            this.sessionId=sessionId == null ? null : sessionId.clone();
            this.refreshExpiresIn=refreshExpiresIn;
        }
        public Status status() { return status; }
        public String token() { return token; }
        public Instant expiresAt() { return expiresAt; }
        public long userId() { return userId; }
        public long authVersion() { return authVersion; }
        public byte[] sessionId() { return sessionId == null ? null : sessionId.clone(); }
        public long refreshExpiresIn() { return refreshExpiresIn; }
        @Override public String toString() { return "Result[status=" + status + "]"; }
    }
    private record Reference(long userId, byte[] sessionId) {}
    private record User(String status, long version) {}
    private record Session(long version, long generation, Instant created, Instant expires,
                           Instant absolute, Instant revoked) {}
    private record Token(long id, long generation, Instant created, Instant expires, Instant used) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final SessionSecrets secrets;
    private final Clock clock;
    private final Duration lifetime;

    public RefreshTokenRotationService(JdbcTemplate jdbc, PlatformTransactionManager manager,
            SessionSecrets secrets, Clock clock, Duration lifetime) {
        this.jdbc=Objects.requireNonNull(jdbc);
        this.transaction=new TransactionTemplate(Objects.requireNonNull(manager));
        // Reuse revocation must commit before the caller observes INVALID/REUSED.
        this.transaction.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.secrets=Objects.requireNonNull(secrets);
        this.clock=Objects.requireNonNull(clock);
        this.lifetime=Objects.requireNonNull(lifetime);
        if (lifetime.compareTo(Duration.ofSeconds(1)) < 0 || lifetime.compareTo(Duration.ofDays(365)) > 0)
            throw new IllegalArgumentException("Invalid refresh lifetime");
    }

    /**
     * A top-level operation: returns only after its own commit. Never call from an
     * existing transaction; reuse revocation must survive application error handling.
     */
    public Result rotate(String raw) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Rotation requires a top-level transaction");
        byte[] hash;
        try { hash=SessionSecrets.digest(raw); }
        catch (IllegalArgumentException invalid) { return result(Status.INVALID); }
        return Objects.requireNonNull(transaction.execute(status -> rotateLocked(hash)));
    }
    private Result rotateLocked(byte[] hash) {
        // Discovery only; all authoritative values are re-read under locks in user -> session -> token order.
        var refs=jdbc.query("""
            SELECT s.user_id,t.session_id FROM auth_refresh_tokens t
            JOIN auth_sessions s ON s.session_id=t.session_id WHERE t.token_hash=?
            """,(rs,n)->new Reference(rs.getLong(1),rs.getBytes(2)),hash);
        if (refs.isEmpty()) return result(Status.INVALID);
        Reference ref=refs.getFirst();
        var users=jdbc.query("SELECT account_status,auth_version FROM users WHERE user_id=? FOR UPDATE",
                (rs,n)->new User(rs.getString(1),rs.getLong(2)),ref.userId());
        if (users.isEmpty()) return result(Status.INVALID);
        var sessions=jdbc.query("""
            SELECT auth_version,current_generation,created_at,expires_at,absolute_expires_at,revoked_at
            FROM auth_sessions WHERE session_id=? AND user_id=? FOR UPDATE
            """,(rs,n)->new Session(rs.getLong(1),rs.getLong(2),
            SessionRepository.instant(rs,"created_at"),SessionRepository.instant(rs,"expires_at"),
            SessionRepository.instant(rs,"absolute_expires_at"),SessionRepository.instant(rs,"revoked_at")),
            ref.sessionId(),ref.userId());
        if (sessions.isEmpty()) return result(Status.INVALID);
        var tokens=jdbc.query("""
            SELECT refresh_token_id,generation,created_at,expires_at,used_at
            FROM auth_refresh_tokens WHERE token_hash=? AND session_id=? FOR UPDATE
            """,(rs,n)->new Token(rs.getLong(1),rs.getLong(2),
            SessionRepository.instant(rs,"created_at"),SessionRepository.instant(rs,"expires_at"),
            SessionRepository.instant(rs,"used_at")),hash,ref.sessionId());
        if (tokens.isEmpty()) return result(Status.INVALID);
        User u=users.getFirst(); Session s=sessions.getFirst(); Token t=tokens.getFirst();
        Instant now=clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        // A known spent token is replay evidence even after its own expiry; retain rows through family expiry.
        if (t.used()!=null && s.revoked()==null && now.isBefore(s.absolute())) {
            jdbc.update("UPDATE auth_sessions SET revoked_at=? WHERE session_id=? AND revoked_at IS NULL",
                    SessionRepository.utc(now.isBefore(s.created()) ? s.created() : now),ref.sessionId());
            return result(Status.REUSED);
        }
        if (!"ACTIVE".equals(u.status()) || u.version()<0 || u.version()!=s.version() || s.revoked()!=null
                || now.isBefore(s.created()) || !now.isBefore(s.expires()) || !now.isBefore(s.absolute())
                || now.isBefore(t.created()) || !now.isBefore(t.expires()) || t.used()!=null
                || t.generation()!=s.generation() || s.generation()==Long.MAX_VALUE)
            return result(Status.INVALID);
        Instant expiry=now.plus(lifetime);
        if (expiry.isAfter(s.absolute())) expiry=s.absolute();
        long refreshExpiresIn=Math.max(0L, Duration.between(now, expiry).getSeconds());
        String next=secrets.newRefreshToken();
        byte[] nextHash=SessionSecrets.digest(next);
        if (jdbc.update("UPDATE auth_refresh_tokens SET used_at=? WHERE refresh_token_id=? AND used_at IS NULL",
                SessionRepository.utc(now),t.id())!=1) throw new IllegalStateException("Token update conflict");
        if (jdbc.update("UPDATE auth_sessions SET current_generation=?, expires_at=? WHERE session_id=? AND current_generation=?",
                s.generation()+1,SessionRepository.utc(expiry),ref.sessionId(),s.generation())!=1) throw new IllegalStateException("Session update conflict");
        // Any SQL/duplicate-key failure escapes and rolls back both preceding updates.
        jdbc.update("""
            INSERT INTO auth_refresh_tokens(session_id,generation,token_hash,created_at,expires_at)
            VALUES (?,?,?,?,?)
            """,ref.sessionId(),s.generation()+1,nextHash,SessionRepository.utc(now),SessionRepository.utc(expiry));
        return new Result(Status.ROTATED,next,expiry,ref.userId(),s.version(),ref.sessionId(),refreshExpiresIn);
    }
    private static Result result(Status status) { return new Result(status,null,null,0,0,null,0L); }
}
