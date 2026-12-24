package com.moneylens.backend.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LogoutRequest(
        @NotBlank
        @Size(max = 128)
        String refreshToken
) {
    @Override
    public String toString() {
        return "LogoutRequest[redacted]";
    }
}
