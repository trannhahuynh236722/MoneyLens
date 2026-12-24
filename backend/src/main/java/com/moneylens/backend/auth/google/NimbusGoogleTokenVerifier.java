package com.moneylens.backend.auth.google;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.server.ResponseStatusException;

public class NimbusGoogleTokenVerifier implements GoogleTokenVerifier {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(NimbusGoogleTokenVerifier.class);

    private static final List<String> ACCEPTED_ISSUERS = List.of(
            "https://accounts.google.com",
            "accounts.google.com"
    );

    private final JwtDecoder jwtDecoder;
    private final GoogleAuthProperties properties;

    public NimbusGoogleTokenVerifier(JwtDecoder jwtDecoder, GoogleAuthProperties properties) {
        this.jwtDecoder = jwtDecoder;
        this.properties = properties;
    }

    @Override
    public GoogleIdTokenClaims verify(String idToken) {
        if (idToken == null || idToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Google ID Token khong duoc de trong");
        }
        if (idToken.length() > 4096) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Google ID Token qua dai");
        }

        final Jwt jwt;
        try {
            jwt = jwtDecoder.decode(idToken);
        } catch (JwtException | IllegalArgumentException ex) {
            log.warn("Google ID Token decode failed: {}", ex.getMessage());
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Google ID Token khong hop le hoac chu ky khong dung");
        }

        // 1. Verify Issuer
        String issuer = jwt.getClaimAsString("iss");
        if (issuer == null || !ACCEPTED_ISSUERS.contains(issuer)) {
            log.warn("Google ID Token issuer invalid: {}", issuer);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Issuer cua Google ID Token khong hop le");
        }

        // 2. Verify Audience
        List<String> audience = jwt.getAudience();
        if (audience == null || !audience.contains(properties.getClientId().trim())) {
            log.warn("Google ID Token audience mismatch: token aud={}, configured clientId={}", audience, properties.getClientId());
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Audience cua Google ID Token khong khop voi Client ID");
        }

        // 3. Verify Authorized Presenter (azp) if present
        String azp = jwt.getClaimAsString("azp");
        if (azp != null && !azp.isBlank()) {
            boolean azpMatchesClient = azp.equals(properties.getClientId().trim());
            boolean azpAllowed = properties.getAllowedAzp() != null && properties.getAllowedAzp().contains(azp);
            if (!azpMatchesClient && !azpAllowed) {
                log.warn("Google ID Token azp not allowed: azp={}, allowedAzp={}", azp, properties.getAllowedAzp());
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authorized presenter (azp) khong nam trong danh sach duoc phep");
            }
        }

        // 4. Verify Subject (sub)
        String subject = jwt.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Subject cua Google ID Token khong hop le");
        }

        // 5. Verify Email & Email Verified
        String email = jwt.getClaimAsString("email");
        if (email == null || email.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Google ID Token khong chua email");
        }

        Object emailVerifiedClaim = jwt.getClaim("email_verified");
        boolean emailVerified = false;
        if (emailVerifiedClaim instanceof Boolean b) {
            emailVerified = b;
        } else if (emailVerifiedClaim instanceof String s) {
            emailVerified = Boolean.parseBoolean(s);
        }
        if (!emailVerified) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email Google chua duoc xac minh");
        }

        String name = jwt.getClaimAsString("name");
        String picture = jwt.getClaimAsString("picture");

        return new GoogleIdTokenClaims(subject, email, emailVerified, name, picture);
    }
}
