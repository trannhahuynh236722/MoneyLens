package com.moneylens.backend.auth.dto;

import jakarta.validation.constraints.NotBlank;

public record PasswordResetResendRequest(
        @NotBlank(message = "Mã yêu cầu không được để trống")
        String resetId
) {}
