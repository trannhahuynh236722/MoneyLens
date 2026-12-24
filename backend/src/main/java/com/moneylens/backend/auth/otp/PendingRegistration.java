package com.moneylens.backend.auth.otp;

import java.time.Instant;

public record PendingRegistration(
        String registrationId,
        String email,
        String fullName,
        String passwordHash,
        byte[] otpHash,
        String purpose,
        String status,
        int attemptCount,
        int maxAttempts,
        int resendCount,
        int maxResends,
        Instant createdAt,
        Instant expiresAt,
        Instant cooldownUntil,
        Instant consumedAt
) {}
