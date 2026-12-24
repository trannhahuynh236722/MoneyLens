package com.moneylens.backend.auth.dto;

public record OtpRegisterResponse(
        String registrationId,
        long expiresInSeconds,
        String message
) {}
