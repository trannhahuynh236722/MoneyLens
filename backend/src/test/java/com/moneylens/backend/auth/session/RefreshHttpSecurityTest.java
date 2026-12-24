package com.moneylens.backend.auth.session;

import com.moneylens.backend.auth.AuthController;
import com.moneylens.backend.auth.AuthService;
import com.moneylens.backend.auth.JwtService;
import com.moneylens.backend.auth.dto.LoginRequest;
import com.moneylens.backend.auth.dto.LoginResponse;
import com.moneylens.backend.auth.dto.RefreshRequest;
import com.moneylens.backend.auth.dto.RefreshResponse;
import com.moneylens.backend.auth.ratelimit.AuthRateLimitConfig;
import com.moneylens.backend.auth.ratelimit.AuthRateLimitInterceptor;
import com.moneylens.backend.auth.ratelimit.AuthRateLimitProperties;
import com.moneylens.backend.auth.security.AuthExceptionHandler;
import com.moneylens.backend.auth.security.AuthRequestBodyAdvice;
import com.moneylens.backend.config.JwtConfig;
import com.moneylens.backend.config.SecurityConfig;
import com.moneylens.backend.user.UserRepository;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RefreshHttpSecurityTest {
    private static final String VALID_TOKEN = "A".repeat(43);
    private final AuthService service = mock(AuthService.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        when(service.login(any())).thenReturn(
                new LoginResponse(7, "Test", "test@example.com", "access-jwt", "Bearer", 1800));
        when(service.refresh(any())).thenReturn(
                new RefreshResponse("new-access-jwt", VALID_TOKEN, "Bearer", 1800, 604800));
        configure(1000, 1000, 1000);
    }

    private void configure(int loginLimit, int registerLimit, int refreshLimit) {
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(service))
                .setControllerAdvice(new AuthRequestBodyAdvice(), new AuthExceptionHandler())
                .addInterceptors(new AuthRateLimitInterceptor(new AuthRateLimitProperties(
                        loginLimit, registerLimit, refreshLimit, Duration.ofSeconds(60), 10000)))
                .build();
    }

    private MockHttpServletRequestBuilder refresh(String body) {
        return post("/api/auth/refresh")
                .contentType("application/json")
                .characterEncoding(StandardCharsets.UTF_8)
                .content(body);
    }

    private void assertSanitizedError(String body, int expectedStatus, String secretToCheck) throws Exception {
        var result = mvc.perform(refresh(body).param("trace", "true").param("message", "true"))
                .andExpect(status().is(expectedStatus))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.status").value(expectedStatus))
                .andExpect(jsonPath("$.path").value("/api/auth/refresh"))
                .andExpect(jsonPath("$.message").doesNotExist())
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andExpect(jsonPath("$.exception").doesNotExist())
                .andExpect(jsonPath("$.errors").doesNotExist())
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        if (secretToCheck != null) {
            assertFalse(result.contains(secretToCheck), result);
        }
    }

    @Test
    void refreshResponseAndRequestRedactTokensInToStringAndSetNoStore() throws Exception {
        var req = new RefreshRequest(VALID_TOKEN);
        var res = new RefreshResponse("access-secret-value", "refresh-secret-value", "Bearer", 1800, 604800);
        assertFalse(req.toString().contains(VALID_TOKEN));
        assertFalse(res.toString().contains("access-secret-value"));
        assertFalse(res.toString().contains("refresh-secret-value"));

        mvc.perform(refresh("{\"refreshToken\":\"" + VALID_TOKEN + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.accessToken").value("new-access-jwt"))
                .andExpect(jsonPath("$.refreshToken").value(VALID_TOKEN))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(1800))
                .andExpect(jsonPath("$.refreshExpiresIn").value(604800));
    }

    @Test
    void blankMissingMalformedAndOversizedRefreshRequestsReturnSanitized400WithoutServiceCall() throws Exception {
        for (String body : new String[]{
                "",
                "{",
                "{}",
                "{\"refreshToken\":null}",
                "{\"refreshToken\":\"\"}",
                "{\"refreshToken\":\"   \"}",
                "{\"refreshToken\":{}}",
                "{\"refreshToken\":\"" + "a".repeat(129) + "\"}"
        }) {
            assertSanitizedError(body, 400, "aaaa");
        }
        verifyNoInteractions(service);
    }

    @Test
    void boundsRefreshBodyAt8192BytesDeclaredAndStreaming() throws Exception {
        String exact = "{\"refreshToken\":\"" + VALID_TOKEN + "\"}";
        exact += " ".repeat(AuthRequestBodyAdvice.MAX_BODY_BYTES - exact.length());
        mvc.perform(refresh(exact)).andExpect(status().isOk());
        assertSanitizedError(exact + " ", 400, VALID_TOKEN);

        var readCount = new AtomicInteger();
        InputStream unbounded = new InputStream() {
            @Override public int read() { readCount.incrementAndGet(); return 'x'; }
            @Override public int read(byte[] b, int off, int len) {
                Arrays.fill(b, off, off + len, (byte) 'x');
                readCount.addAndGet(len);
                return len;
            }
        };
        var streamMsg = new MockHttpInputMessage(unbounded);
        var param = new MethodParameter(AuthController.class.getMethod("refresh", RefreshRequest.class), 0);
        var err = assertThrows(ResponseStatusException.class, () -> new AuthRequestBodyAdvice()
                .beforeBodyRead(streamMsg, param, RefreshRequest.class, null));
        assertEquals(HttpStatus.BAD_REQUEST, err.getStatusCode());
        assertEquals(AuthRequestBodyAdvice.MAX_BODY_BYTES + 1, readCount.get());

        var declaredMsg = new MockHttpInputMessage(new InputStream() {
            @Override public int read() { throw new AssertionError("Body must not be read"); }
        });
        declaredMsg.getHeaders().setContentLength(AuthRequestBodyAdvice.MAX_BODY_BYTES + 1);
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () ->
                new AuthRequestBodyAdvice().beforeBodyRead(declaredMsg, param, RefreshRequest.class, null))
                .getStatusCode());
    }

    @Test
    void refreshRateLimitIsIndependentAndCountsInvalidAttempts() throws Exception {
        configure(1, 1, 2);
        assertSanitizedError("{\"refreshToken\":\"\"}", 400, null);
        when(service.refresh(any())).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, VALID_TOKEN));
        assertSanitizedError("{\"refreshToken\":\"" + VALID_TOKEN + "\"}", 401, VALID_TOKEN);

        mvc.perform(refresh("{\"refreshToken\":\"" + VALID_TOKEN + "\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(content().json("{\"status\":429,\"error\":\"Too Many Requests\"}"));

        // Login and register allowances remain intact.
        mvc.perform(post("/api/auth/login").contentType("application/json")
                        .content("{\"email\":\"test@example.com\",\"password\":\"password123\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/register").contentType("application/json")
                        .content("{\"fullName\":\"Test\",\"email\":\"test@example.com\",\"password\":\"password123\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void bindsRefreshLimitPropertyAndRejectsNonPositiveValues() {
        var runner = new ApplicationContextRunner().withUserConfiguration(AuthRateLimitConfig.class);
        runner.withPropertyValues("moneylens.auth.rate-limit.refresh-limit=7").run(context -> {
            assertNull(context.getStartupFailure());
            assertEquals(7, context.getBean(AuthRateLimitProperties.class).refreshLimit());
        });
        runner.withPropertyValues("moneylens.auth.rate-limit.refresh-limit=0")
                .run(context -> assertNotNull(context.getStartupFailure()));
    }

    @Test
    void jwtSigningFailureAfterRotationCommitThrowsWithoutFakeSuccess() {
        var jdbc = mock(JdbcTemplate.class);
        var manager = mock(PlatformTransactionManager.class);
        var rotation = mock(RefreshTokenRotationService.class);
        var jwt = mock(JwtService.class);
        var users = mock(UserRepository.class);
        byte[] sid = new byte[16];
        var rotated = mock(RefreshTokenRotationService.Result.class);
        when(rotated.status()).thenReturn(RefreshTokenRotationService.Status.ROTATED);
        when(rotated.userId()).thenReturn(7L);
        when(rotated.sessionId()).thenReturn(sid);
        when(rotated.authVersion()).thenReturn(2L);
        when(rotated.token()).thenReturn("new-refresh-token");
        when(rotated.refreshExpiresIn()).thenReturn(604800L);

        when(rotation.rotate(VALID_TOKEN)).thenReturn(rotated);
        when(jwt.generateAccessToken(7L, sid, 2L)).thenThrow(new IllegalStateException("signing failed"));

        var mode = new SessionMode(true);
        var authService = new AuthService(
                users,
                jwt,
                30,
                mode,
                providerOf(mock(SessionLoginService.class)),
                providerOf(rotation),
                providerOf(mock(SessionRevocationService.class))
        );
        assertThrows(IllegalStateException.class, () -> authService.refresh(new RefreshRequest(VALID_TOKEN)));
        verify(rotation, times(1)).rotate(VALID_TOKEN);
        verify(jwt, times(1)).generateAccessToken(7L, sid, 2L);
        assertNotNull(jdbc);
        assertNotNull(manager);
    }

    @Test
    void legacyModeOffRejectsRefreshWithoutTouchingDatabaseOrJwt() {
        var users = mock(UserRepository.class);
        var jwt = mock(JwtService.class);
        var legacyService = new AuthService(users, jwt, 30);

        var err = assertThrows(ResponseStatusException.class,
                () -> legacyService.refresh(new RefreshRequest(VALID_TOKEN)));
        assertEquals(HttpStatus.UNAUTHORIZED, err.getStatusCode());
        verifyNoInteractions(users, jwt);
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfig.class, JwtConfig.class, AuthController.class, AuthService.class,
            JwtService.class, AuthRateLimitConfig.class, AuthRequestBodyAdvice.class,
            AuthExceptionHandler.class, SessionMode.Config.class})
    static class LegacyOffWebConfig {
        @Bean UserRepository userRepository() {
            var repo = mock(UserRepository.class);
            when(repo.findLocalUserByEmail("legacy@example.com")).thenReturn(Optional.of(
                    new UserRepository.LocalUser(11, "Legacy", "legacy@example.com",
                            new BCryptPasswordEncoder(4).encode("Password123!"), "ACTIVE")));
            return repo;
        }
        @Bean SessionRepository sessionRepository() { return mock(SessionRepository.class); }
        @Bean Clock sessionClock() { return Clock.systemUTC(); }
    }

    @Test
    void legacyOffSpringWebAllowsLoginAndRejectsRefreshWithSanitized401() {
        new WebApplicationContextRunner()
                .withUserConfiguration(LegacyOffWebConfig.class)
                .withPropertyValues(
                        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                        "moneylens.jwt.issuer=moneylens-backend",
                        "moneylens.jwt.access-token-minutes=30")
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    MockMvc wired = MockMvcBuilders.webAppContextSetup(context)
                            .addFilters(context.getBean("springSecurityFilterChain", jakarta.servlet.Filter.class))
                            .build();
                    wired.perform(post("/api/auth/login").contentType("application/json")
                                    .content("{\"email\":\"legacy@example.com\",\"password\":\"Password123!\"}"))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.accessToken").isString())
                            .andExpect(jsonPath("$.refreshToken").doesNotExist());

                    wired.perform(post("/api/auth/refresh").contentType("application/json")
                                    .content("{\"refreshToken\":\"" + VALID_TOKEN + "\"}"))
                            .andExpect(status().isUnauthorized())
                            .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                            .andExpect(jsonPath("$.status").value(401))
                            .andExpect(jsonPath("$.path").value("/api/auth/refresh"))
                            .andExpect(jsonPath("$.accessToken").doesNotExist())
                            .andExpect(jsonPath("$.refreshToken").doesNotExist());

                    verifyNoInteractions(context.getBean(SessionRepository.class));
                });
    }

    private static <T> org.springframework.beans.factory.ObjectProvider<T> providerOf(T instance) {
        return new org.springframework.beans.factory.ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }
}
