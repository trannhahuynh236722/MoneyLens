package com.moneylens.backend.auth.google;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "moneylens.auth.google")
public class GoogleAuthProperties {
    private boolean enabled = false;
    private String clientId = "";
    private List<String> allowedAzp = new ArrayList<>();
    private String jwkSetUri = "https://www.googleapis.com/oauth2/v3/certs";
    private long clockSkewSeconds = 30;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public List<String> getAllowedAzp() {
        return allowedAzp;
    }

    public void setAllowedAzp(List<String> allowedAzp) {
        this.allowedAzp = allowedAzp != null ? allowedAzp : new ArrayList<>();
    }

    public String getJwkSetUri() {
        return jwkSetUri;
    }

    public void setJwkSetUri(String jwkSetUri) {
        this.jwkSetUri = jwkSetUri;
    }

    public long getClockSkewSeconds() {
        return clockSkewSeconds;
    }

    public void setClockSkewSeconds(long clockSkewSeconds) {
        this.clockSkewSeconds = clockSkewSeconds;
    }

    private static final List<String> TRUSTED_JWKS_HOSTS = List.of(
            "www.googleapis.com",
            "googleapis.com",
            "accounts.google.com"
    );

    public void validate() {
        if (enabled) {
            if (clientId == null || clientId.trim().isEmpty() || isPlaceholder(clientId)) {
                throw new IllegalStateException("Google Sign-In is enabled but Web Client ID is missing or invalid");
            }
            if (jwkSetUri == null || jwkSetUri.trim().isEmpty()) {
                throw new IllegalStateException("Google Sign-In is enabled but JWK Set URI is missing");
            }
            try {
                java.net.URI uri = java.net.URI.create(jwkSetUri.trim());
                String host = uri.getHost();
                if (host == null) {
                    throw new IllegalStateException("JWK Set URI co host khong hop le");
                }
                boolean isGoogle = TRUSTED_JWKS_HOSTS.contains(host.toLowerCase(java.util.Locale.ROOT));
                boolean isLocalhost = host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1") || host.equals("::1");
                if (!isGoogle && !isLocalhost) {
                    throw new IllegalStateException("JWK Set URI phai tro toi may chu Google duoc tin cay (www.googleapis.com) hoac loopback test, khong chap nhan host: " + host);
                }
                if (isGoogle && !"https".equalsIgnoreCase(uri.getScheme())) {
                    throw new IllegalStateException("JWK Set URI cua Google phai su dung giao thuc HTTPS");
                }
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException("JWK Set URI khong hop le: " + ex.getMessage());
            }
        }
    }

    private static boolean isPlaceholder(String id) {
        String lower = id.trim().toLowerCase();
        return lower.contains("placeholder") || lower.contains("your-client-id") || lower.contains("example.com");
    }
}
