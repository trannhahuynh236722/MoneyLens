
package com.moneylens.backend.auth;

import com.moneylens.backend.config.JwtConfig;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.JwsHeader;

import static org.junit.jupiter.api.Assertions.*;

class JwtExpirationTest {

    private static final String ISSUER = "moneylens-backend";

    // Khoa gia chi dung trong unit test
    private SecretKey createTestKey() {
        byte[] bytes = new byte[32];
        Arrays.fill(bytes, (byte) 42);

        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    private String createToken(
            JwtEncoder encoder,
            Instant issuedAt,
            Instant expiresAt
    ) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject("1")
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .build();

        JwsHeader header = JwsHeader
                .with(MacAlgorithm.HS256)
                .type("JWT")
                .build();

        return encoder.encode(
                JwtEncoderParameters.from(header, claims)
        ).getTokenValue();
    }

    @Test
    void validTokenShouldBeAccepted() {

        JwtConfig config = new JwtConfig();
        SecretKey key = createTestKey();

        JwtEncoder encoder = config.jwtEncoder(key);
        JwtDecoder decoder = config.jwtDecoder(key, ISSUER);

        Instant now = Instant.now();

        String token = createToken(
                encoder,
                now.minus(5, ChronoUnit.SECONDS),
                now.plus(30, ChronoUnit.MINUTES)
        );

        assertEquals("1", decoder.decode(token).getSubject());
    }

    @Test
    void expiredTokenShouldBeRejected() {

        JwtConfig config = new JwtConfig();
        SecretKey key = createTestKey();

        JwtEncoder encoder = config.jwtEncoder(key);
        JwtDecoder decoder = config.jwtDecoder(key, ISSUER);

        Instant now = Instant.now();

        // Token duoc cap 2 gio truoc
        // Va da het han 1 gio truoc
        String token = createToken(
                encoder,
                now.minus(2, ChronoUnit.HOURS),
                now.minus(1, ChronoUnit.HOURS)
        );

        assertThrows(
                JwtValidationException.class,
                () -> decoder.decode(token)
        );
    }
}
