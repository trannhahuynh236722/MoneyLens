package com.moneylens.backend.auth.google;

public interface GoogleTokenVerifier {
    /**
     * Verifies the given Google ID Token.
     *
     * @param idToken the raw ID Token string
     * @return verified claims extracted from the ID token
     * @throws org.springframework.web.server.ResponseStatusException if token is invalid, expired, or untrusted
     */
    GoogleIdTokenClaims verify(String idToken);
}
