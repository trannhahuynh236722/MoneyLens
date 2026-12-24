package com.moneylens.backend.auth.dto;

public record PasswordResetConfirmResponse(
        String status,
        String message
) {}
