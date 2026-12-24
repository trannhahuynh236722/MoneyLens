package com.moneylens.backend.auth.dto;

public record PasswordResetVerifyResponse(
        String resetId,
        String resetToken,
        String message
) {}
