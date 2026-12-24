package com.moneylens.backend.auth.security;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.nio.charset.StandardCharsets;

public final class Utf8PasswordValidator implements ConstraintValidator<Utf8Password, String> {
    public static boolean exceedsLimit(String password) {
        return password != null && password.getBytes(StandardCharsets.UTF_8).length > 72;
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        // Requiredness and the existing 8-character minimum are validated separately.
        return !exceedsLimit(value);
    }
}
