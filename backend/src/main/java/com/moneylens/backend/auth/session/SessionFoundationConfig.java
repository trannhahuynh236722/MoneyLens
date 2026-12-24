package com.moneylens.backend.auth.session;

import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** Only registers components; no startup SQL and no endpoint activation. */
@Configuration(proxyBeanMethods = false)
public class SessionFoundationConfig {
    public static final Duration IDLE_TIMEOUT = Duration.ofDays(7);
    public static final Duration ABSOLUTE_TIMEOUT = Duration.ofDays(30);

    @Bean Clock sessionClock() { return Clock.systemUTC(); }
    @Bean SessionSecrets sessionSecrets() { return new SessionSecrets(); }
    @Bean SessionRepository sessionRepository(JdbcTemplate jdbc) { return new SessionRepository(jdbc); }
    @Bean RefreshTokenRepository refreshTokenRepository(JdbcTemplate jdbc) { return new RefreshTokenRepository(jdbc); }
    @Bean SessionRevocationService sessionRevocationService(
            JdbcTemplate jdbc, PlatformTransactionManager manager, Clock sessionClock) {
        return new SessionRevocationService(jdbc, manager, sessionClock);
    }
    @Bean SessionLoginService sessionLoginService(JdbcTemplate jdbc, PlatformTransactionManager manager,
            SessionSecrets secrets, SessionRepository sessions, RefreshTokenRepository tokens,
            com.moneylens.backend.auth.JwtService jwt, Clock sessionClock) {
        return new SessionLoginService(jdbc, manager, secrets, sessions, tokens, jwt,
                sessionClock, IDLE_TIMEOUT, ABSOLUTE_TIMEOUT);
    }
    @Bean RefreshTokenRotationService refreshTokenRotationService(
            JdbcTemplate jdbc, PlatformTransactionManager manager, SessionSecrets secrets, Clock sessionClock) {
        return new RefreshTokenRotationService(jdbc, manager, secrets, sessionClock, IDLE_TIMEOUT);
    }
}
