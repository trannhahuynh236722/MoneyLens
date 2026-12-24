package com.moneylens.backend.email;

/**
 * Thrown when email delivery fails or when the sender is in a disabled state.
 */
public class EmailDeliveryException extends RuntimeException {

    public EmailDeliveryException(String message) {
        super(message);
    }

    public EmailDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
