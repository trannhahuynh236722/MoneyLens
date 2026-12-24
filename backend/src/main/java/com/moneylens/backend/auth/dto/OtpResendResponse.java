package com.moneylens.backend.auth.dto;

public record OtpResendResponse(
        String registrationId,
        long expiresInSeconds,
        long cooldownSeconds,
        String message
) {}
