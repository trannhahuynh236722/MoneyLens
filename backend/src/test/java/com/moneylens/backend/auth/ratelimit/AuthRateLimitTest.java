package com.moneylens.backend.auth.ratelimit;

import com.moneylens.backend.auth.AuthController;
import com.moneylens.backend.auth.AuthService;
import com.moneylens.backend.auth.dto.*;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AuthRateLimitTest {
    private final AtomicLong ticker = new AtomicLong();
    private final AuthService service = mock(AuthService.class);
    private MockMvc mvc;

    @RestController
    static class OtherController {
        @GetMapping("/api/other")
        String other() { return "unchanged"; }
    }

    @BeforeEach
    void setup() {
        when(service.login(any())).thenReturn(
                new LoginResponse(7, "Test", "test@example.com", "token", "Bearer", 1800));
        when(service.register(any())).thenReturn(new RegisterResponse(7, "Test", "test@example.com"));
        configure(2, 1, 100);
    }

    private void configure(int login, int register, int capacity) {
        var interceptor = new AuthRateLimitInterceptor(
                new AuthRateLimitProperties(login, register, Duration.ofSeconds(10), capacity), ticker::get);
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(service), new OtherController())
                .addInterceptors(interceptor).build();
    }

    private MockHttpServletRequestBuilder auth(String operation, String ip) {
        String body = operation.equals("login")
                ? "{\"email\":\"test@example.com\",\"password\":\"password123\"}"
                : "{\"fullName\":\"Test\",\"email\":\"test@example.com\",\"password\":\"password123\"}";
        return post("/api/auth/" + operation).contentType("application/json").content(body)
                .with(request -> { request.setRemoteAddr(ip); return request; });
    }

    @Test
    void validRequestsPreserveSuccessContractsAndSeparateEndpointBudgets() throws Exception {
        mvc.perform(auth("login", "1")).andExpect(status().isOk())
                .andExpect(content().json("{\"userId\":7,\"fullName\":\"Test\",\"email\":\"test@example.com\","
                        + "\"accessToken\":\"token\",\"tokenType\":\"Bearer\",\"expiresIn\":1800}"))
                .andExpect(header().doesNotExist("Retry-After"));
        mvc.perform(auth("login", "1")).andExpect(status().isOk());
        mvc.perform(auth("register", "1")).andExpect(status().isCreated())
                .andExpect(content().json("{\"userId\":7,\"fullName\":\"Test\",\"email\":\"test@example.com\"}"));
        mvc.perform(auth("login", "1")).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "10"));
        mvc.perform(auth("register", "1")).andExpect(status().isTooManyRequests());
        verify(service, times(2)).login(any());
        verify(service).register(any());
    }

    @Test
    void expiresAtBoundaryAndRejectedRequestsDoNotExtendWindow() throws Exception {
        mvc.perform(auth("register", "1")).andExpect(status().isCreated());
        ticker.set(8_100_000_000L);
        mvc.perform(auth("register", "1")).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "2"));
        ticker.set(10_000_000_000L);
        mvc.perform(auth("register", "1")).andExpect(status().isCreated());
    }

    @Test
    void concurrentRequestsAdmitExactlyConfiguredLimit() throws Exception {
        configure(7, 1, 100);
        try (var pool = Executors.newFixedThreadPool(16)) {
            var start = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                futures.add(pool.submit(() -> {
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return mvc.perform(auth("login", "same-ip")).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            int allowed = 0;
            for (var future : futures) {
                int status = future.get(10, TimeUnit.SECONDS);
                if (status == 200) allowed++;
                else assertEquals(429, status);
            }
            assertEquals(7, allowed);
        }
        verify(service, times(7)).login(any());
    }

    @Test
    void ignoresSpoofedForwardingHeadersAndSeparatesConnectionIps() throws Exception {
        mvc.perform(auth("register", "real-ip").header("X-Forwarded-For", "fake-1"))
                .andExpect(status().isCreated());
        mvc.perform(auth("register", "real-ip").header("X-Forwarded-For", "fake-2")
                        .header("Forwarded", "for=fake-3"))
                .andExpect(status().isTooManyRequests());
        mvc.perform(auth("register", "another-real-ip")).andExpect(status().isCreated());
    }

    @Test
    void boundedCapacityRejectsNewKeysWithoutEvictingLiveCountersAndReclaimsExpiredKeys() throws Exception {
        configure(1, 1, 2);
        mvc.perform(auth("login", "1")).andExpect(status().isOk());
        mvc.perform(auth("login", "2")).andExpect(status().isOk());
        for (int i = 3; i < 30; i++) {
            mvc.perform(auth("login", Integer.toString(i))).andExpect(status().isTooManyRequests())
                    .andExpect(header().string("Retry-After", "10"));
        }
        mvc.perform(auth("login", "1")).andExpect(status().isTooManyRequests());
        ticker.set(10_000_000_000L);
        mvc.perform(auth("login", "3")).andExpect(status().isOk());
        mvc.perform(auth("login", "4")).andExpect(status().isOk());
    }

    @Test
    void preservesExistingErrorsAndCountsFailedAttempts() throws Exception {
        when(service.login(any())).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        mvc.perform(auth("login", "1")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").contentType("application/json").content("{}")
                .with(request -> { request.setRemoteAddr("1"); return request; }))
                .andExpect(status().isBadRequest());
        mvc.perform(auth("login", "1")).andExpect(status().isTooManyRequests());
        when(service.register(any())).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        mvc.perform(auth("register", "1")).andExpect(status().isConflict());
    }

    @Test
    void otherApisRemainUnaffectedEvenWhenCapacityIsFull() throws Exception {
        configure(1, 1, 1);
        mvc.perform(auth("login", "1")).andExpect(status().isOk());
        for (int i = 0; i < 5; i++) {
            mvc.perform(get("/api/other")).andExpect(status().isOk())
                    .andExpect(content().string("unchanged"))
                    .andExpect(header().doesNotExist("Retry-After"));
        }
    }

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    @org.springframework.web.servlet.config.annotation.EnableWebMvc
    @org.springframework.context.annotation.Import(AuthRateLimitConfig.class)
    static class MvcConfiguration {
        @org.springframework.context.annotation.Bean
        AuthController authController() {
            AuthService service = mock(AuthService.class);
            when(service.login(any())).thenReturn(
                    new LoginResponse(7, "Test", "test@example.com", "token", "Bearer", 1800));
            return new AuthController(service);
        }

        @org.springframework.context.annotation.Bean
        OtherController otherController() { return new OtherController(); }
    }

    @Test
    void mvcConfigurationActuallyRegistersInterceptor() {
        new org.springframework.boot.test.context.runner.WebApplicationContextRunner()
                .withUserConfiguration(MvcConfiguration.class)
                .withPropertyValues("moneylens.auth.rate-limit.login-limit=1")
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    MockMvc wiredMvc = MockMvcBuilders.webAppContextSetup(context).build();
                    wiredMvc.perform(auth("login", "1")).andExpect(status().isOk());
                    wiredMvc.perform(auth("login", "1")).andExpect(status().isTooManyRequests())
                            .andExpect(header().string("Retry-After", "60"));
                    wiredMvc.perform(get("/api/other")).andExpect(status().isOk());
                });
    }

    @Test
    void bindsConfigurationAndRejectsUnsafeValues() {
        var runner = new ApplicationContextRunner().withUserConfiguration(AuthRateLimitConfig.class);
        runner.withPropertyValues("moneylens.auth.rate-limit.login-limit=3",
                "moneylens.auth.rate-limit.register-limit=2", "moneylens.auth.rate-limit.window=2s",
                "moneylens.auth.rate-limit.max-entries=20").run(context -> {
            assertNull(context.getStartupFailure());
            var properties = context.getBean(AuthRateLimitProperties.class);
            assertEquals(3, properties.loginLimit());
            assertEquals(2, properties.registerLimit());
            assertEquals(Duration.ofSeconds(2), properties.window());
            assertEquals(20, properties.maxEntries());
        });
        runner.withPropertyValues("moneylens.auth.rate-limit.login-limit=0")
                .run(context -> assertNotNull(context.getStartupFailure()));
        runner.run(context -> {
            assertNull(context.getStartupFailure());
            assertEquals(10, context.getBean(AuthRateLimitProperties.class).loginLimit());
        });
    }
}
