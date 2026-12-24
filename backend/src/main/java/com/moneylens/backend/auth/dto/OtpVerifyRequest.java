package com.moneylens.backend.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record OtpVerifyRequest(
        @NotBlank(message = "Ma dang ky khong duoc de trong")
        @Size(min = 36, max = 36, message = "Ma dang ky khong hop le")
        String registrationId,

        @NotBlank(message = "Ma OTP khong duoc de trong")
        @Pattern(regexp = "^[0-9]{6}$", message = "Ma OTP phai gom 6 chu so")
        String otp
) {}
