package com.moneylens.backend.auth.session;

import com.moneylens.backend.auth.JwtService;
import com.moneylens.backend.user.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

/** Top-level transaction for issuing the initial session after primary credential verification. */
public final class SessionLoginService {
    public static final class Result {
        private final String accessToken;
        private final String refreshToken;
        private final long refreshExpiresIn;
        Result(String accessToken, String refreshToken, long refreshExpiresIn) {
            this.accessToken=accessToken; this.refreshToken=refreshToken; this.refreshExpiresIn=refreshExpiresIn;
        }
        public String accessToken() { return accessToken; }
        public String refreshToken() { return refreshToken; }
        public long refreshExpiresIn() { return refreshExpiresIn; }
        @Override public String toString() { return "SessionLoginResult[redacted]"; }
    }
    private record LockedUser(String status, String hash, String provider, long version, String email, String googleId) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final SessionSecrets secrets;
    private final SessionRepository sessions;
    private final RefreshTokenRepository tokens;
    private final JwtService jwt;
    private final Clock clock;
    private final Duration idle;
    private final Duration absolute;

    public SessionLoginService(JdbcTemplate jdbc, PlatformTransactionManager manager,
            SessionSecrets secrets, SessionRepository sessions, RefreshTokenRepository tokens,
            JwtService jwt, Clock clock, Duration idle, Duration absolute) {
        this.jdbc=Objects.requireNonNull(jdbc); this.tx=new TransactionTemplate(Objects.requireNonNull(manager));
        this.secrets=Objects.requireNonNull(secrets); this.sessions=Objects.requireNonNull(sessions);
        this.tokens=Objects.requireNonNull(tokens); this.jwt=Objects.requireNonNull(jwt);
        this.clock=Objects.requireNonNull(clock); this.idle=Objects.requireNonNull(idle);
        this.absolute=Objects.requireNonNull(absolute);
        if (idle.isNegative() || idle.isZero() || absolute.compareTo(idle)<0)
            throw new IllegalArgumentException("Invalid session lifetimes");
    }

    /** The caller has verified the password against verifiedUser.passwordHash(). */
    public Result issue(UserRepository.LocalUser verifiedUser) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Session login requires a top-level transaction");
        return Objects.requireNonNull(tx.execute(status -> {
            var user = lockUser(verifiedUser.userId());
            if (!"ACTIVE".equals(user.status()) || !"LOCAL".equals(user.provider())
                    || user.hash()==null || !user.hash().equals(verifiedUser.passwordHash())
                    || !user.email().equals(verifiedUser.email()) || user.version()<0)
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
            return issueLockedSession(verifiedUser.userId(), user.version());
        }));
    }

    /** The caller has verified the Google ID token against verifiedUser.googleId(). */
    public Result issueGoogle(UserRepository.GoogleUser verifiedUser) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Session login requires a top-level transaction");
        return Objects.requireNonNull(tx.execute(status -> {
            var user = lockUser(verifiedUser.userId());
            if (!"ACTIVE".equals(user.status()) || !"GOOGLE".equals(user.provider())
                    || user.hash()!=null
                    || verifiedUser.googleId()==null || user.googleId()==null || !user.googleId().equals(verifiedUser.googleId())
                    || verifiedUser.email()==null || user.email()==null || !user.email().equals(verifiedUser.email())
                    || user.version()<0)
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
            return issueLockedSession(verifiedUser.userId(), user.version());
        }));
    }

    private LockedUser lockUser(long userId) {
        var rows = jdbc.query("""
            SELECT account_status,password_hash,auth_provider,auth_version,email,google_id
            FROM users WHERE user_id=? FOR UPDATE
            """, (rs,n)->new LockedUser(rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4),rs.getString(5),rs.getString(6)),
            userId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return rows.getFirst();
    }

    private Result issueLockedSession(long userId, long authVersion) {
        Instant now=clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant absoluteExpiry=now.plus(absolute), expiry=now.plus(idle);
        if(expiry.isAfter(absoluteExpiry)) expiry=absoluteExpiry;
        byte[] sessionId=secrets.newSessionId();
        String refresh=secrets.newRefreshToken();
        if(!sessions.create(sessionId,userId,null,null,now,expiry,absoluteExpiry)
                || !tokens.create(sessionId,0,refresh,now,expiry))
            throw new IllegalStateException("Session creation failed");
        String access=jwt.generateAccessToken(userId,sessionId,authVersion);
        return new Result(access,refresh,Duration.between(now,expiry).getSeconds());
    }
}
