package com.moneylens.backend.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record OtpResendRequest(
        @NotBlank(message = "Ma dang ky khong duoc de trong")
        @Size(min = 36, max = 36, message = "Ma dang ky khong hop le")
        String registrationId
) {}
