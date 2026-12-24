package com.moneylens.backend.auth.dto;

public record RefreshResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresIn,
        long refreshExpiresIn
) {
    @Override
    public String toString() {
        return "RefreshResponse[redacted]";
    }
}
