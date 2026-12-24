package com.moneylens.backend.auth.passwordreset;

import java.time.Instant;

public record PasswordResetEntity(
        String resetId,
        Long userId,
        String email,
        byte[] otpHash,
        String purpose,
        String status,
        int attemptCount,
        int maxAttempts,
        int resendCount,
        int maxResends,
        byte[] resetTokenHash,
        Instant createdAt,
        Instant expiresAt,
        Instant cooldownUntil,
        Instant consumedAt
) {}
