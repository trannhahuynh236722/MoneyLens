package com.moneylens.backend.email;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

import java.net.URI;
import java.util.Locale;

/**
 * Environment-driven Resend API configuration properties for {@link ResendEmailSender}.
 * Credentials are never hardcoded and {@link #toString()} masks sensitive fields.
 */
@ConfigurationProperties(prefix = "moneylens.email.resend")
public class ResendEmailProperties {

    private static final int MAX_TIMEOUT_MS = 60_000;

    private String apiKey = "";
    private String fromAddress = "";
    private String fromName = "MoneyLens";
    private String baseUrl = "https://api.resend.com";
    private int connectTimeoutMs = 5000;
    private int readTimeoutMs = 10000;

    public static ResendEmailProperties fromEnvironment(Environment env) {
        if (env == null) {
            return new ResendEmailProperties();
        }
        ResendEmailProperties props = Binder.get(env)
                .bind("moneylens.email.resend", Bindable.of(ResendEmailProperties.class))
                .orElseGet(ResendEmailProperties::new);

        if (props.getApiKey().isBlank()) {
            String fallbackKey = firstNonBlank(
                    env.getProperty("RESEND_API_KEY"),
                    env.getProperty("MONEYLENS_RESEND_API_KEY")
            );
            if (fallbackKey != null) {
                props.setApiKey(fallbackKey);
            }
        }
        if (props.getFromAddress().isBlank()) {
            String fallbackFrom = firstNonBlank(
                    env.getProperty("RESEND_FROM_EMAIL"),
                    env.getProperty("MONEYLENS_RESEND_FROM_ADDRESS")
            );
            if (fallbackFrom != null) {
                props.setFromAddress(fallbackFrom);
            }
        }
        if (props.getFromName().isBlank()) {
            String fallbackName = firstNonBlank(
                    env.getProperty("RESEND_FROM_NAME"),
                    env.getProperty("MONEYLENS_RESEND_FROM_NAME")
            );
            if (fallbackName != null) {
                props.setFromName(fallbackName);
            }
        }
        if (props.getBaseUrl().isBlank()) {
            String fallbackBaseUrl = env.getProperty("RESEND_API_BASE_URL");
            if (fallbackBaseUrl != null && !fallbackBaseUrl.isBlank()) {
                props.setBaseUrl(fallbackBaseUrl);
            }
        }
        return props;
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        if (b != null && !b.isBlank()) {
            return b;
        }
        return null;
    }

    public void validateForResend() {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Resend API key (RESEND_API_KEY) is required when MAIL_PROVIDER=resend");
        }
        if (containsLineBreak(apiKey)) {
            throw new IllegalStateException("Resend API key contains invalid characters");
        }
        if (fromAddress == null || fromAddress.isBlank()) {
            throw new IllegalStateException("Resend sender address (RESEND_FROM_EMAIL) is required when MAIL_PROVIDER=resend");
        }
        if (fromName != null && containsLineBreak(fromName)) {
            throw new IllegalStateException("Resend sender name contains invalid line breaks");
        }
        try {
            EmailRecipient.of(fromAddress, fromName);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Resend sender address is invalid: " + ex.getMessage());
        }

        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("Resend baseUrl is required");
        }
        URI uri;
        try {
            uri = URI.create(baseUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Resend baseUrl is invalid");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme)) {
            if (!("http".equals(scheme) && isLoopbackHost(host))) {
                throw new IllegalStateException("Resend baseUrl must use HTTPS (HTTP allowed only for loopback tests)");
            }
        }

        validateTimeout("connectTimeoutMs", connectTimeoutMs);
        validateTimeout("readTimeoutMs", readTimeoutMs);
    }

    private static void validateTimeout(String name, int value) {
        if (value <= 0 || value > MAX_TIMEOUT_MS) {
            throw new IllegalStateException("Resend " + name + " must be between 1 and " + MAX_TIMEOUT_MS + " ms");
        }
    }

    private static boolean containsLineBreak(String value) {
        return value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0;
    }

    private static boolean isLoopbackHost(String host) {
        return "localhost".equals(host) || "127.0.0.1".equals(host) || "::1".equals(host) || "[::1]".equals(host);
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey != null ? apiKey.trim() : "";
    }

    public String getFromAddress() {
        return fromAddress;
    }

    public void setFromAddress(String fromAddress) {
        this.fromAddress = fromAddress != null ? fromAddress.trim() : "";
    }

    public String getFromName() {
        return fromName;
    }

    public void setFromName(String fromName) {
        this.fromName = fromName != null ? fromName.trim() : "";
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl != null ? baseUrl.trim() : "";
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    @Override
    public String toString() {
        return "ResendEmailProperties{" +
                "apiKey='" + (apiKey == null || apiKey.isBlank() ? "<empty>" : "***") + '\'' +
                ", fromAddress='" + (fromAddress == null || fromAddress.isBlank() ? "<empty>" : "***") + '\'' +
                ", baseUrl='" + baseUrl + '\'' +
                ", connectTimeoutMs=" + connectTimeoutMs +
                ", readTimeoutMs=" + readTimeoutMs +
                '}';
    }
}
