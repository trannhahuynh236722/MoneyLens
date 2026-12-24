package com.moneylens.backend.auth.dto;

import com.moneylens.backend.auth.security.Utf8Password;
import jakarta.validation.constraints.NotBlank;

public record PasswordResetConfirmRequest(
        @NotBlank(message = "Mã yêu cầu không được để trống")
        String resetId,

        @NotBlank(message = "Mã xác thực không được để trống")
        String resetToken,

        @NotBlank(message = "Mật khẩu mới không được để trống")
        @Utf8Password
        String newPassword
) {}
