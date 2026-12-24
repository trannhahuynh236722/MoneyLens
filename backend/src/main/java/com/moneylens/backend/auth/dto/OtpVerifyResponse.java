package com.moneylens.backend.auth.dto;

public record OtpVerifyResponse(
        String status,
        String message,
        long userId,
        String email
) {}
