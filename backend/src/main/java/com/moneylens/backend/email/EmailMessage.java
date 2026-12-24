package com.moneylens.backend.email;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable rendered email message ready for delivery.
 * Primary secret protection is enforced architecturally through strictly typed template parameters;
 * keyword assertion serves as defense-in-depth against accidental token leakage.
 */
public record EmailMessage(
        EmailRecipient recipient,
        EmailType type,
        String subject,
        String textBody,
        String htmlBody,
        Instant createdAt
) {
    public EmailMessage {
        Objects.requireNonNull(recipient, "Recipient cannot be null");
        Objects.requireNonNull(type, "EmailType cannot be null");
        Objects.requireNonNull(subject, "Subject cannot be null");
        Objects.requireNonNull(textBody, "TextBody cannot be null");

        subject = subject.trim();
        textBody = textBody.trim();

        if (subject.isEmpty()) {
            throw new IllegalArgumentException("Subject cannot be blank");
        }
        if (textBody.isEmpty()) {
            throw new IllegalArgumentException("Text body cannot be blank");
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }

        // Defense-in-depth assertion: Templates must never contain auth tokens or raw credential keys
        assertNoSecretsLeaked(subject);
        assertNoSecretsLeaked(textBody);
        if (htmlBody != null) {
            assertNoSecretsLeaked(htmlBody);
        }
    }

    private static void assertNoSecretsLeaked(String content) {
        String lower = content.toLowerCase();
        if (lower.contains("bearer ") || lower.contains("password_hash")
                || lower.contains("refreshtoken") || lower.contains("refresh_token")
                || lower.contains("sessionsecrets")) {
            throw new IllegalArgumentException("Email content must never contain tokens, hashes or session secrets");
        }
    }

    public static EmailMessage of(EmailRecipient recipient, EmailType type, String subject, String textBody) {
        return new EmailMessage(recipient, type, subject, textBody, null, Instant.now());
    }

    public static EmailMessage of(EmailRecipient recipient, EmailType type, String subject, String textBody, String htmlBody) {
        return new EmailMessage(recipient, type, subject, textBody, htmlBody, Instant.now());
    }
}
