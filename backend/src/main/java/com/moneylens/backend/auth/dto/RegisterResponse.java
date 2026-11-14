package com.moneylens.backend.auth.dto;

public record RegisterResponse(
        long userId,
        String fullName,
        String email
) {}