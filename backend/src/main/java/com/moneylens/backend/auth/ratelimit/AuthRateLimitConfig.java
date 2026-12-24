package com.moneylens.backend.auth.ratelimit;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthRateLimitProperties.class)
public class AuthRateLimitConfig implements WebMvcConfigurer {
    private final AuthRateLimitInterceptor interceptor;
    private final EmailOtpRateLimiter emailOtpRateLimiter;

    public AuthRateLimitConfig(AuthRateLimitProperties properties) {
        this.interceptor = new AuthRateLimitInterceptor(properties);
        this.emailOtpRateLimiter = new EmailOtpRateLimiter(properties);
    }

    @Bean
    public EmailOtpRateLimiter emailOtpRateLimiter() {
        return emailOtpRateLimiter;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // Match resolved controller methods so MVC path aliases cannot bypass the limiter.
        registry.addInterceptor(interceptor);
    }
}
