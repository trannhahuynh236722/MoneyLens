
package com.moneylens.backend.auth.dto;

public record LoginResponse(
        long userId,
        String fullName,
        String email,
        String accessToken,
        String tokenType,
        long expiresIn,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        String refreshToken,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Long refreshExpiresIn
) {
    public LoginResponse(long userId, String fullName, String email, String accessToken,
            String tokenType, long expiresIn) {
        this(userId, fullName, email, accessToken, tokenType, expiresIn, null, null);
    }
    @Override public String toString() { return "LoginResponse[redacted]"; }
}
