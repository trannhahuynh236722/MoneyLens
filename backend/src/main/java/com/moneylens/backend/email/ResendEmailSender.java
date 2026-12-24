package com.moneylens.backend.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Resend REST API implementation of {@link EmailSender}.
 * Retained alongside {@link SmtpEmailSender} so the backend can switch providers via MAIL_PROVIDER.
 * Enforces single-attempt delivery and strict zero-leak logging/error reporting.
 */
public class ResendEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(ResendEmailSender.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient httpClient;
    private final URI endpointUri;
    private final String apiKey;
    private final String fromHeader;
    private final Duration readTimeout;

    public ResendEmailSender(ResendEmailProperties properties) {
        this(properties, buildDefaultHttpClient(properties));
    }

    ResendEmailSender(ResendEmailProperties properties, HttpClient httpClient) {
        Objects.requireNonNull(properties, "ResendEmailProperties cannot be null");
        properties.validateForResend();
        this.httpClient = Objects.requireNonNull(httpClient, "HttpClient cannot be null");
        this.apiKey = properties.getApiKey();
        String base = properties.getBaseUrl().replaceAll("/+$", "");
        this.endpointUri = URI.create(base + "/emails");
        String fromAddress = properties.getFromAddress();
        String fromName = properties.getFromName();
        this.fromHeader = (fromName != null && !fromName.isBlank())
                ? fromName + " <" + fromAddress + ">"
                : fromAddress;
        this.readTimeout = Duration.ofMillis(properties.getReadTimeoutMs());
    }

    private static HttpClient buildDefaultHttpClient(ResendEmailProperties properties) {
        Objects.requireNonNull(properties, "ResendEmailProperties cannot be null");
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()))
                .build();
    }

    @Override
    public void send(EmailMessage message) {
        Objects.requireNonNull(message, "Email message cannot be null");
        validateHeaderSafety(message);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", fromHeader);
        payload.put("to", List.of(message.recipient().email()));
        payload.put("subject", message.subject());
        payload.put("text", message.textBody());
        if (message.htmlBody() != null && !message.htmlBody().isBlank()) {
            payload.put("html", message.htmlBody());
        }

        String jsonBody;
        try {
            jsonBody = JSON.writeValueAsString(payload);
        } catch (RuntimeException ex) {
            throw new EmailDeliveryException("Resend email payload serialization failed");
        }

        HttpRequest request = HttpRequest.newBuilder(endpointUri)
                .timeout(readTimeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();

        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                log.info("Resend email dispatched: type={}", message.type());
                return;
            }
            String category = classifyHttpStatus(status);
            log.warn("Resend email delivery failed: type={}, category={}, status={}", message.type(), category, status);
            throw new EmailDeliveryException("Resend email delivery failed: " + category);
        } catch (HttpTimeoutException ex) {
            log.warn("Resend email delivery failed: type={}, category=TIMEOUT", message.type());
            throw new EmailDeliveryException("Resend email delivery failed: TIMEOUT");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Resend email delivery failed: type={}, category=INTERRUPTED", message.type());
            throw new EmailDeliveryException("Resend email delivery failed: INTERRUPTED");
        } catch (IOException ex) {
            log.warn("Resend email delivery failed: type={}, category=CONNECTION_FAILED", message.type());
            throw new EmailDeliveryException("Resend email delivery failed: CONNECTION_FAILED");
        }
    }

    private static String classifyHttpStatus(int status) {
        if (status == 401 || status == 403) {
            return "AUTHENTICATION_OR_DOMAIN_FAILED";
        }
        if (status == 429) {
            return "RATE_LIMITED";
        }
        if (status >= 400 && status < 500) {
            return "DELIVERY_REJECTED";
        }
        return "PROVIDER_ERROR";
    }

    private static void validateHeaderSafety(EmailMessage message) {
        if (containsLineBreak(message.subject())) {
            throw new EmailDeliveryException("Invalid email subject header");
        }
        String recipientName = message.recipient().fullName();
        if (recipientName != null && containsLineBreak(recipientName)) {
            throw new EmailDeliveryException("Invalid email recipient header");
        }
    }

    private static boolean containsLineBreak(String value) {
        return value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0;
    }
}
