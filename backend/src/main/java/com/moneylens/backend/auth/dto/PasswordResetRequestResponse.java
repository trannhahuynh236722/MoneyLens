package com.moneylens.backend.auth.dto;

public record PasswordResetRequestResponse(
        String resetId,
        long expiresInSeconds,
        long cooldownSeconds,
        String message
) {}
