package com.moneylens.backend.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record OtpRegisterRequest(
        @NotBlank(message = "Ho ten khong duoc de trong")
        @Size(max = 120, message = "Ho ten toi da 120 ky tu")
        String fullName,

        @NotBlank(message = "Email khong duoc de trong")
        @Email(message = "Email khong dung dinh dang")
        @Size(max = 150, message = "Email toi da 150 ky tu")
        String email,

        @NotBlank(message = "Mat khau khong duoc de trong")
        @Size(min = 8, max = 72, message = "Mat khau phai tu 8 den 72 ky tu")
        String password
) {}
