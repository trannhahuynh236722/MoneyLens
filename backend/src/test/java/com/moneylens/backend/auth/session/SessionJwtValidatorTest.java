package com.moneylens.backend.auth.session;

import java.time.*;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SessionJwtValidatorTest {
    private static final Instant NOW=Instant.parse("2026-11-23T00:00:00Z");
    private final SessionRepository sessions=mock(SessionRepository.class);
    private final SessionJwtValidator validator=new SessionJwtValidator(sessions,Clock.fixed(NOW,ZoneOffset.UTC));
    private final byte[] id=new byte[16];

    private Jwt token(String sub,String sid,Object version) {
        var b=Jwt.withTokenValue("synthetic").header("alg","HS256").issuer("qa")
                .subject(sub).issuedAt(NOW.minusSeconds(1)).expiresAt(NOW.plusSeconds(60));
        if(sid!=null) b.claim("sid",sid);
        if(version!=null) b.claim("auth_version",version);
        return b.build();
    }
    @Test void validClaimsRequireMatchingActiveSession() {
        when(sessions.findActive(any(byte[].class),eq(NOW))).thenReturn(Optional.of(
                new SessionRepository.Session(7,2,0,NOW.minusSeconds(2),NOW.plusSeconds(60),
                        NOW.plusSeconds(120),null)));
        assertFalse(validator.validate(token("7",SessionIdCodec.encode(id),2L)).hasErrors());
        assertTrue(validator.validate(token("8",SessionIdCodec.encode(id),2L)).hasErrors());
        assertTrue(validator.validate(token("7",SessionIdCodec.encode(id),3L)).hasErrors());
    }
    @Test void legacyMalformedAndDatabaseFailureAreRejected() {
        assertTrue(validator.validate(token("7",null,2L)).hasErrors());
        assertTrue(validator.validate(token("7","invalid",2L)).hasErrors());
        assertTrue(validator.validate(token("7",SessionIdCodec.encode(id),"2")).hasErrors());
        assertTrue(validator.validate(token("0",SessionIdCodec.encode(id),2L)).hasErrors());
        when(sessions.findActive(any(byte[].class),eq(NOW))).thenThrow(
                new org.springframework.jdbc.CannotGetJdbcConnectionException("unavailable"));
        assertTrue(validator.validate(token("7",SessionIdCodec.encode(id),2L)).hasErrors());
    }
}
