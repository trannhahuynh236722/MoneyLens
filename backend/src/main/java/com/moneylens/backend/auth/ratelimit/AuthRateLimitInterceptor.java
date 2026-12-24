package com.moneylens.backend.auth.ratelimit;

import com.moneylens.backend.auth.AuthController;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/** Per-process fixed windows. All attempts count, including validation/authentication failures. */
public final class AuthRateLimitInterceptor implements HandlerInterceptor {
    private record Key(String address, String operation) {}
    private static final class Window {
        final long started;
        int attempts;
        Window(long started) { this.started = started; }
    }

    private final AuthRateLimitProperties properties;
    private final LongSupplier ticker;
    // Insertion order is expiration order because every entry uses the same window duration.
    private final Map<Key, Window> windows = new LinkedHashMap<>();

    public AuthRateLimitInterceptor(AuthRateLimitProperties properties) {
        this(properties, System::nanoTime);
    }

    AuthRateLimitInterceptor(AuthRateLimitProperties properties, LongSupplier ticker) {
        this.properties = properties;
        this.ticker = ticker;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if (!(handler instanceof HandlerMethod method)
                || !AuthController.class.isAssignableFrom(method.getBeanType())
                || !"POST".equals(request.getMethod())) {
            return true;
        }
        String operation = method.getMethod().getName();
        int limit;
        if (operation.equals("login") || operation.equals("loginWithGoogle")) {
            limit = properties.loginLimit();
        } else if (operation.startsWith("register")) {
            limit = properties.registerLimit();
        } else if (operation.startsWith("passwordReset")) {
            limit = properties.registerLimit();
        } else if (operation.equals("refresh")) {
            limit = properties.refreshLimit();
        } else if (operation.equals("logout")) {
            limit = properties.logoutLimit();
        } else if (operation.equals("logoutAll")) {
            limit = properties.logoutAllLimit();
        } else {
            return true;
        }
        // Never parse X-Forwarded-For/Forwarded. Keep server.forward-headers-strategy=none.
        long retryAfter = acquire(new Key(request.getRemoteAddr(), operation), limit);
        if (retryAfter == 0) {
            return true;
        }
        response.setStatus(429);
        response.setHeader("Retry-After", Long.toString(retryAfter));
        response.setContentType("application/json");
        response.getWriter().write("{\"status\":429,\"error\":\"Too Many Requests\"}");
        return false;
    }

    private synchronized long acquire(Key key, int limit) {
        long now = ticker.getAsLong();
        long duration = properties.window().toNanos();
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
                // Do not evict live counters: IP churn must not reset existing limits.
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
