package com.moneylens.backend.email;

/**
 * Pluggable email delivery contract for MoneyLens.
 */
public interface EmailSender {

    /**
     * Sends an email message.
     *
     * @param message the rendered email message
     * @throws EmailDeliveryException if the delivery fails or if the sender is not configured
     */
    void send(EmailMessage message);
}
