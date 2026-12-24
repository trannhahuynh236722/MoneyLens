package com.moneylens.backend.email;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Value object representing a validated email recipient.
 * Validation error messages intentionally omit user email addresses to prevent PII leakage.
 */
public record EmailRecipient(String email, String fullName) {

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    public EmailRecipient {
        Objects.requireNonNull(email, "Email address cannot be null");
        email = email.trim();
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new IllegalArgumentException("Invalid email format");
        }
        if (email.length() > 150) {
            throw new IllegalArgumentException("Email address exceeds maximum length of 150 characters");
        }
        if (fullName != null) {
            fullName = fullName.trim();
            if (fullName.length() > 120) {
                throw new IllegalArgumentException("Recipient name exceeds maximum length of 120 characters");
            }
            if (fullName.isEmpty()) {
                fullName = null;
            }
        }
    }

    public static EmailRecipient of(String email) {
        return new EmailRecipient(email, null);
    }

    public static EmailRecipient of(String email, String fullName) {
        return new EmailRecipient(email, fullName);
    }
}
