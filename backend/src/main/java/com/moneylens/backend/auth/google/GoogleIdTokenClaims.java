package com.moneylens.backend.auth.google;

public record GoogleIdTokenClaims(
        String subject,
        String email,
        boolean emailVerified,
        String name,
        String picture
) {
    public GoogleIdTokenClaims {
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("Subject (sub) must not be blank");
        }
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Email must not be blank");
        }
    }
}
