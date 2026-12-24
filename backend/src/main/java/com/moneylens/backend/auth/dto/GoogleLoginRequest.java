package com.moneylens.backend.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record GoogleLoginRequest(
        @NotBlank(message = "Google ID Token khong duoc de trong")
        @Size(max = 4096, message = "Google ID Token qua dai")
        String idToken
) {
    @Override
    public String toString() {
        return "GoogleLoginRequest[idToken=[PROTECTED]]";
    }
}
