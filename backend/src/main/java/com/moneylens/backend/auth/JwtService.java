
package com.moneylens.backend.auth;

import java.time.Duration;
import java.time.Instant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.stereotype.Service;

@Service
public class JwtService {

    private final JwtEncoder jwtEncoder;
    private final String issuer;
    private final long accessTokenMinutes;

    public JwtService(
            JwtEncoder jwtEncoder,
            @Value("${moneylens.jwt.issuer}") String issuer,
            @Value("${moneylens.jwt.access-token-minutes}") long accessTokenMinutes
    ) {
        if (accessTokenMinutes <= 0) {
            throw new IllegalArgumentException(
                    "JWT access token lifetime must be positive"
            );
        }

        this.jwtEncoder = jwtEncoder;
        this.issuer = issuer;
        this.accessTokenMinutes = accessTokenMinutes;
    }

    /** Session-bound token; callers must establish and commit a matching session. */
    public String generateAccessToken(long userId, byte[] sessionId, long authVersion) {
        if (userId <= 0 || authVersion < 0) throw new IllegalArgumentException("Invalid token claims");
        String sid = com.moneylens.backend.auth.session.SessionIdCodec.encode(sessionId);
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer).subject(Long.toString(userId))
                .claim("sid", sid).claim("auth_version", authVersion)
                .issuedAt(now).expiresAt(now.plus(Duration.ofMinutes(accessTokenMinutes))).build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    public String generateAccessToken(long userId) {

        if (userId <= 0) {
            throw new IllegalArgumentException(
                    "Invalid user ID"
            );
        }

        Instant now = Instant.now();

        Instant expiresAt = now.plus(
                Duration.ofMinutes(accessTokenMinutes)
        );

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(Long.toString(userId))
                .issuedAt(now)
                .expiresAt(expiresAt)
                .build();

        JwsHeader header = JwsHeader
                .with(MacAlgorithm.HS256)
                .type("JWT")
                .build();

        return jwtEncoder.encode(
                JwtEncoderParameters.from(header, claims)
        ).getTokenValue();
    }
}
