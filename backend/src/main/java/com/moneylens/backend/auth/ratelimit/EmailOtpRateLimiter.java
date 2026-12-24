package com.moneylens.backend.auth.ratelimit;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Per-email fixed-window rate limiter for OTP dispatch endpoints (registration & password reset).
 * Complements IP-based limiting in {@link AuthRateLimitInterceptor} to prevent email bombing across rotating IPs.
 * Bounded in-memory per JVM; never logs email addresses or OTP values.
 */
public final class EmailOtpRateLimiter {

    private record Key(String email, String purpose) {}

    private static final class Window {
        final long started;
        int attempts;

        Window(long started) {
            this.started = started;
        }
    }

    private final AuthRateLimitProperties properties;
    private final LongSupplier ticker;
    private final Map<Key, Window> windows = new LinkedHashMap<>();

    public EmailOtpRateLimiter(AuthRateLimitProperties properties) {
        this(properties, System::nanoTime);
    }

    public EmailOtpRateLimiter(AuthRateLimitProperties properties, LongSupplier ticker) {
        this.properties = Objects.requireNonNull(properties, "properties cannot be null");
        this.ticker = Objects.requireNonNull(ticker, "ticker cannot be null");
    }

    public void checkAndAcquire(String email, String purpose) {
        if (email == null || email.isBlank()) {
            return;
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        String normalizedPurpose = purpose == null ? "OTP" : purpose.trim().toUpperCase(Locale.ROOT);

        long retryAfterSeconds = acquire(new Key(normalizedEmail, normalizedPurpose), properties.emailOtpLimit());
        if (retryAfterSeconds > 0) {
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Bạn đã gửi quá nhiều yêu cầu mã xác thực cho email này. Vui lòng thử lại sau "
                            + retryAfterSeconds + " giây."
            );
        }
    }

    private synchronized long acquire(Key key, int limit) {
        long now = ticker.getAsLong();
        long duration = properties.emailOtpWindow().toNanos();
        var iterator = windows.entrySet().iterator();
        while (iterator.hasNext()) {
            if (now - iterator.next().getValue().started < duration) {
                break;
            }
            iterator.remove();
        }
        Window window = windows.get(key);
        if (window == null) {
            if (windows.size() >= properties.maxEntries()) {
                return retrySeconds(duration - (now - windows.values().iterator().next().started));
            }
            window = new Window(now);
            windows.put(key, window);
        }
        if (window.attempts >= limit) {
            return retrySeconds(duration - (now - window.started));
        }
        window.attempts++;
        return 0;
    }

    private static long retrySeconds(long nanos) {
        return Math.max(1, (nanos + 999_999_999L) / 1_000_000_000L);
    }
}
