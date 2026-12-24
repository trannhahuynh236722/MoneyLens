package com.moneylens.backend.auth.otp;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.core.env.Environment;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

@ConfigurationProperties("moneylens.auth.otp")
public record OtpProperties(
        String secret,
        @DefaultValue("5m") Duration ttl,
        @DefaultValue("5") int maxAttempts,
        @DefaultValue("60s") Duration cooldown,
        @DefaultValue("3") int maxResends,
        @DefaultValue("false") boolean requireVerifiedRegistration
) {
    public OtpProperties(String secret, Duration ttl, int maxAttempts, Duration cooldown, int maxResends) {
        this(secret, ttl, maxAttempts, cooldown, maxResends, false);
    }

    @ConstructorBinding
    public OtpProperties {
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            ttl = Duration.ofMinutes(5);
        }
        if (maxAttempts < 1) {
            maxAttempts = 5;
        }
        if (cooldown == null || cooldown.isNegative()) {
            cooldown = Duration.ofSeconds(60);
        }
        if (maxResends < 1) {
            maxResends = 3;
        }
    }

    public byte[] resolveSecret(Environment env) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "moneylens.auth.otp.secret is required and must be configured with at least 32 bytes. " +
                    "Fallback secrets are strictly prohibited."
            );
        }

        byte[] bytes = secret.trim().getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException("moneylens.auth.otp.secret must be at least 32 bytes for HMAC-SHA256 security");
        }
        return bytes;
    }
}

