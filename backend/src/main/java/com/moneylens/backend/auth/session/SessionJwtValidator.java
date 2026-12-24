package com.moneylens.backend.auth.session;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.springframework.dao.DataAccessException;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jwt.Jwt;

/** Required session and strict iat/exp checks in opt-in Session QA mode. */
public final class SessionJwtValidator implements OAuth2TokenValidator<Jwt> {
    private final SessionRepository sessions;
    private final Clock clock;

    public SessionJwtValidator(SessionRepository sessions, Clock clock) {
        this.sessions=Objects.requireNonNull(sessions); this.clock=Objects.requireNonNull(clock);
    }
    @Override public OAuth2TokenValidatorResult validate(Jwt jwt) {
        try {
            Object subClaim=jwt.getClaims().get("sub"), sidClaim=jwt.getClaims().get("sid");
            Object versionClaim=jwt.getClaims().get("auth_version");
            if (!(subClaim instanceof String sub) || !sub.matches("[1-9][0-9]{0,18}")
                    || !(sidClaim instanceof String sid)
                    || !(versionClaim instanceof Integer || versionClaim instanceof Long)) return invalid();
            long user=Long.parseLong(sub), version=((Number)versionClaim).longValue();
            if(user<=0 || version<0) return invalid();
            byte[] id=SessionIdCodec.decode(sid);
            Instant now=clock.instant(), issued=jwt.getIssuedAt(), expiry=jwt.getExpiresAt();
            if(issued==null || expiry==null || issued.isAfter(now) || !expiry.isAfter(now)
                    || !expiry.isAfter(issued)) return invalid();
            var session=sessions.findActive(id,now);
            if(session.isEmpty() || session.get().userId()!=user || session.get().authVersion()!=version)
                return invalid();
            return OAuth2TokenValidatorResult.success();
        } catch (IllegalArgumentException | DataAccessException invalid) {
            return invalid();
        }
    }
    private static OAuth2TokenValidatorResult invalid() {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token","Invalid credentials",null));
    }
}
