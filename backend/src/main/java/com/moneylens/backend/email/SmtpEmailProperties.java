package com.moneylens.backend.email;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

import java.util.Locale;

/**
 * Environment-driven SMTP configuration properties for {@link SmtpEmailSender}.
 * Credentials are never hardcoded and {@link #toString()} masks sensitive fields.
 */
@ConfigurationProperties(prefix = "moneylens.email.smtp")
public class SmtpEmailProperties {

    private static final int MAX_TIMEOUT_MS = 60_000;

    private String host = "";
    private int port = 587;
    private String username = "";
    private String password = "";
    private String fromAddress = "";
    private String fromName = "MoneyLens";
    private boolean auth = true;
    private boolean starttls = true;
    private boolean ssl = false;
    private boolean checkServerIdentity = true;
    private String sslTrust = "";
    private boolean allowInsecurePlaintext = false;
    private int connectTimeoutMs = 5000;
    private int readTimeoutMs = 5000;
    private int writeTimeoutMs = 5000;

    public static SmtpEmailProperties fromEnvironment(Environment env) {
        if (env == null) {
            return new SmtpEmailProperties();
        }
        return Binder.get(env)
                .bind("moneylens.email.smtp", Bindable.of(SmtpEmailProperties.class))
                .orElseGet(SmtpEmailProperties::new);
    }

    public void validateForSmtp() {
        if (host == null || host.isBlank()) {
            throw new IllegalStateException("SMTP host (moneylens.email.smtp.host) is required when provider=smtp");
        }
        String trimmedHost = host.trim();
        if (containsControlOrWhitespace(trimmedHost)) {
            throw new IllegalStateException("SMTP host contains invalid characters");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalStateException("SMTP port must be between 1 and 65535");
        }
        if (fromAddress == null || fromAddress.isBlank()) {
            throw new IllegalStateException("SMTP sender address (moneylens.email.smtp.from-address) is required when provider=smtp");
        }
        if (fromName != null && (fromName.indexOf('\r') >= 0 || fromName.indexOf('\n') >= 0)) {
            throw new IllegalStateException("SMTP sender name contains invalid line breaks");
        }
        try {
            EmailRecipient.of(fromAddress, fromName);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("SMTP sender address is invalid: " + ex.getMessage());
        }

        if (auth) {
            if (username == null || username.isBlank() || password == null || password.isBlank()) {
                throw new IllegalStateException("SMTP authentication is enabled but username or password is missing");
            }
        }

        if (starttls && ssl) {
            throw new IllegalStateException("SMTP configuration cannot enable both STARTTLS and implicit SSL simultaneously");
        }

        if (!starttls && !ssl) {
            if (!allowInsecurePlaintext) {
                throw new IllegalStateException("SMTP TLS (STARTTLS or SSL) must be enabled");
            }
            if (!isLoopbackHost(trimmedHost)) {
                throw new IllegalStateException("Plaintext SMTP is only permitted for loopback test hosts");
            }
        }

        if (sslTrust != null && !sslTrust.isBlank() && "*".equals(sslTrust.trim())) {
            throw new IllegalStateException("Wildcard SMTP SSL trust ('*') is strictly prohibited");
        }

        validateTimeout("connectTimeoutMs", connectTimeoutMs);
        validateTimeout("readTimeoutMs", readTimeoutMs);
        validateTimeout("writeTimeoutMs", writeTimeoutMs);
    }

    private static void validateTimeout(String name, int value) {
        if (value <= 0 || value > MAX_TIMEOUT_MS) {
            throw new IllegalStateException("SMTP " + name + " must be between 1 and " + MAX_TIMEOUT_MS + " ms");
        }
    }

    private static boolean containsControlOrWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLoopbackHost(String trimmedHost) {
        String lower = trimmedHost.toLowerCase(Locale.ROOT);
        return "localhost".equals(lower)
                || "127.0.0.1".equals(lower)
                || "::1".equals(lower)
                || "[::1]".equals(lower);
    }

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host != null ? host : "";
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username != null ? username : "";
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password != null ? password : "";
    }

    public String getFromAddress() {
        return fromAddress;
    }

    public void setFromAddress(String fromAddress) {
        this.fromAddress = fromAddress != null ? fromAddress : "";
    }

    public String getFromName() {
        return fromName;
    }

    public void setFromName(String fromName) {
        this.fromName = fromName != null ? fromName : "";
    }

    public boolean isAuth() {
        return auth;
    }

    public void setAuth(boolean auth) {
        this.auth = auth;
    }

    public boolean isStarttls() {
        return starttls;
    }

    public void setStarttls(boolean starttls) {
        this.starttls = starttls;
    }

    public boolean isSsl() {
        return ssl;
    }

    public void setSsl(boolean ssl) {
        this.ssl = ssl;
    }

    public boolean isCheckServerIdentity() {
        return checkServerIdentity;
    }

    public void setCheckServerIdentity(boolean checkServerIdentity) {
        this.checkServerIdentity = checkServerIdentity;
    }

    public String getSslTrust() {
        return sslTrust;
    }

    public void setSslTrust(String sslTrust) {
        this.sslTrust = sslTrust != null ? sslTrust : "";
    }

    public boolean isAllowInsecurePlaintext() {
        return allowInsecurePlaintext;
    }

    public void setAllowInsecurePlaintext(boolean allowInsecurePlaintext) {
        this.allowInsecurePlaintext = allowInsecurePlaintext;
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

    public int getWriteTimeoutMs() {
        return writeTimeoutMs;
    }

    public void setWriteTimeoutMs(int writeTimeoutMs) {
        this.writeTimeoutMs = writeTimeoutMs;
    }

    @Override
    public String toString() {
        return "SmtpEmailProperties{" +
                "host='" + host + '\'' +
                ", port=" + port +
                ", username='" + (username == null || username.isBlank() ? "<empty>" : "***") + '\'' +
                ", password='" + (password == null || password.isBlank() ? "<empty>" : "***") + '\'' +
                ", fromAddress='" + (fromAddress == null || fromAddress.isBlank() ? "<empty>" : "***") + '\'' +
                ", auth=" + auth +
                ", starttls=" + starttls +
                ", ssl=" + ssl +
                ", checkServerIdentity=" + checkServerIdentity +
                ", connectTimeoutMs=" + connectTimeoutMs +
                ", readTimeoutMs=" + readTimeoutMs +
                ", writeTimeoutMs=" + writeTimeoutMs +
                '}';
    }
}
