package com.moneylens.backend.auth.ratelimit;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("moneylens.auth.rate-limit")
public record AuthRateLimitProperties(
        @DefaultValue("10") int loginLimit,
        @DefaultValue("5") int registerLimit,
        @DefaultValue("20") int refreshLimit,
        @DefaultValue("20") int logoutLimit,
        @DefaultValue("10") int logoutAllLimit,
        @DefaultValue("60s") Duration window,
        @DefaultValue("10000") int maxEntries,
        @DefaultValue("5") int emailOtpLimit,
        @DefaultValue("15m") Duration emailOtpWindow) {
    @ConstructorBinding
    public AuthRateLimitProperties {
        if (loginLimit < 1 || registerLimit < 1 || refreshLimit < 1
                || logoutLimit < 1 || logoutAllLimit < 1 || maxEntries < 1
                || emailOtpLimit < 1
                || window == null || window.compareTo(Duration.ofSeconds(1)) < 0
                || window.compareTo(Duration.ofDays(1)) > 0
                || emailOtpWindow == null || emailOtpWindow.compareTo(Duration.ofSeconds(1)) < 0
                || emailOtpWindow.compareTo(Duration.ofDays(1)) > 0) {
            throw new IllegalArgumentException("Auth rate limits/capacity must be positive; window must be 1s..1d");
        }
    }

    public AuthRateLimitProperties(int loginLimit, int registerLimit, Duration window, int maxEntries) {
        this(loginLimit, registerLimit, 20, 20, 10, window, maxEntries, 5, Duration.ofMinutes(15));
    }

    public AuthRateLimitProperties(int loginLimit, int registerLimit, int refreshLimit,
            Duration window, int maxEntries) {
        this(loginLimit, registerLimit, refreshLimit, 20, 10, window, maxEntries, 5, Duration.ofMinutes(15));
    }

    public AuthRateLimitProperties(int loginLimit, int registerLimit, int refreshLimit, int logoutLimit,
            int logoutAllLimit, Duration window, int maxEntries) {
        this(loginLimit, registerLimit, refreshLimit, logoutLimit, logoutAllLimit, window, maxEntries,
                5, Duration.ofMinutes(15));
    }
}
