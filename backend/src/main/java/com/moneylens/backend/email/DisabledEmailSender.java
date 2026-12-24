package com.moneylens.backend.email;

import java.util.Objects;

/**
 * Fail-closed default implementation of {@link EmailSender}.
 * Throws {@link EmailDeliveryException} if invoked without a configured email provider,
 * preventing silent failures or false delivery assertions.
 */
public final class DisabledEmailSender implements EmailSender {

    private final String reason;

    public DisabledEmailSender() {
        this("No email delivery provider is configured. Outgoing email delivery is disabled.");
    }

    public DisabledEmailSender(String reason) {
        this.reason = Objects.requireNonNull(reason, "Reason cannot be null");
    }

    @Override
    public void send(EmailMessage message) {
        throw new EmailDeliveryException(reason);
    }

    public String reason() {
        return reason;
    }
}
