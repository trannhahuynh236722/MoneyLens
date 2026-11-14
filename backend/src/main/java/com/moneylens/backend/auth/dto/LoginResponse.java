
package com.moneylens.backend.auth.dto;

public record LoginResponse(
        long userId,
        String fullName,
        String email
) {}
