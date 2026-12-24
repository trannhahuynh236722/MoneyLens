package com.moneylens.backend.auth.dto;

public record PasswordResetResendResponse(
        String resetId,
        long expiresInSeconds,
        long cooldownSeconds,
        String message
) {}
