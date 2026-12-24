package com.moneylens.backend.auth.google;

import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.server.ResponseStatusException;

@Configuration
public class GoogleAuthConfig {

    @Bean
    @ConditionalOnProperty(prefix = "moneylens.auth.google", name = "enabled", havingValue = "true")
    public GoogleTokenVerifier realGoogleTokenVerifier(GoogleAuthProperties properties) {
        properties.validate();
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(properties.getJwkSetUri())
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(new JwtTimestampValidator(Duration.ofSeconds(properties.getClockSkewSeconds())));
        return new NimbusGoogleTokenVerifier(decoder, properties);
    }

    @Bean
    @ConditionalOnProperty(prefix = "moneylens.auth.google", name = "enabled", havingValue = "false", matchIfMissing = true)
    public GoogleTokenVerifier disabledGoogleTokenVerifier() {
        return idToken -> {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Dang nhap Google chua duoc kich hoat tren he thong");
        };
    }
}
