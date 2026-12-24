package com.moneylens.backend.auth.session;

import com.moneylens.backend.auth.AuthController;
import com.moneylens.backend.auth.AuthService;
import com.moneylens.backend.auth.JwtService;
import com.moneylens.backend.auth.dto.LogoutRequest;
import com.moneylens.backend.auth.ratelimit.AuthRateLimitConfig;
import com.moneylens.backend.auth.ratelimit.AuthRateLimitInterceptor;
import com.moneylens.backend.auth.ratelimit.AuthRateLimitProperties;
import com.moneylens.backend.auth.security.AuthExceptionHandler;
import com.moneylens.backend.auth.security.AuthRequestBodyAdvice;
import com.moneylens.backend.config.JwtConfig;
import com.moneylens.backend.config.SecurityConfig;
import com.moneylens.backend.user.UserRepository;
import jakarta.servlet.Filter;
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
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class LogoutHttpSecurityTest {
    private static final String VALID_TOKEN = "B".repeat(43);
    private final AuthService service = mock(AuthService.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        configure(1000, 1000, 1000, 1000, 1000);
    }

    private void configure(int loginLimit, int registerLimit, int refreshLimit, int logoutLimit, int logoutAllLimit) {
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(service))
                .setControllerAdvice(new AuthRequestBodyAdvice(), new AuthExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .addInterceptors(new AuthRateLimitInterceptor(new AuthRateLimitProperties(
                        loginLimit, registerLimit, refreshLimit, logoutLimit, logoutAllLimit,
                        Duration.ofSeconds(60), 10000)))
                .build();
    }

    private MockHttpServletRequestBuilder logoutReq(String body) {
        return post("/api/auth/logout")
                .contentType("application/json")
                .characterEncoding(StandardCharsets.UTF_8)
                .content(body);
    }

    private void assertSanitizedLogoutError(String body, int expectedStatus, String secretToCheck) throws Exception {
        var result = mvc.perform(logoutReq(body).param("trace", "true").param("message", "true"))
                .andExpect(status().is(expectedStatus))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.status").value(expectedStatus))
                .andExpect(jsonPath("$.path").value("/api/auth/logout"))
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
    void logoutRequestRedactsToStringAndSuccessfulLogoutReturns204NoStore() throws Exception {
        var req = new LogoutRequest(VALID_TOKEN);
        assertFalse(req.toString().contains(VALID_TOKEN));

        mvc.perform(logoutReq("{\"refreshToken\":\"" + VALID_TOKEN + "\"}"))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(content().string(""));
        verify(service).logout(new LogoutRequest(VALID_TOKEN));
    }

    @Test
    void blankMissingMalformedAndOversizedLogoutRequestsReturnSanitized400WithoutServiceCall() throws Exception {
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
            assertSanitizedLogoutError(body, 400, "aaaa");
        }
        verifyNoInteractions(service);
    }

    @Test
    void boundsLogoutBodyAt8192BytesDeclaredAndStreaming() throws Exception {
        String exact = "{\"refreshToken\":\"" + VALID_TOKEN + "\"}";
        exact += " ".repeat(AuthRequestBodyAdvice.MAX_BODY_BYTES - exact.length());
        mvc.perform(logoutReq(exact)).andExpect(status().isNoContent());
        assertSanitizedLogoutError(exact + " ", 400, VALID_TOKEN);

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
        var param = new MethodParameter(AuthController.class.getMethod("logout", LogoutRequest.class), 0);
        var err = assertThrows(ResponseStatusException.class, () -> new AuthRequestBodyAdvice()
                .beforeBodyRead(streamMsg, param, LogoutRequest.class, null));
        assertEquals(HttpStatus.BAD_REQUEST, err.getStatusCode());
        assertEquals(AuthRequestBodyAdvice.MAX_BODY_BYTES + 1, readCount.get());

        var declaredMsg = new MockHttpInputMessage(new InputStream() {
            @Override public int read() { throw new AssertionError("Body must not be read"); }
        });
        declaredMsg.getHeaders().setContentLength(AuthRequestBodyAdvice.MAX_BODY_BYTES + 1);
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () ->
                new AuthRequestBodyAdvice().beforeBodyRead(declaredMsg, param, LogoutRequest.class, null))
                .getStatusCode());
    }

    @Test
    void logoutAndLogoutAllHaveIndependentRateLimits() throws Exception {
        configure(1, 1, 1, 2, 1);
        assertSanitizedLogoutError("{\"refreshToken\":\"\"}", 400, null);
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, VALID_TOKEN)).when(service).logout(any());
        assertSanitizedLogoutError("{\"refreshToken\":\"" + VALID_TOKEN + "\"}", 401, VALID_TOKEN);

        mvc.perform(logoutReq("{\"refreshToken\":\"" + VALID_TOKEN + "\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(content().json("{\"status\":429,\"error\":\"Too Many Requests\"}"));

        // logoutAll, refresh, login remain unaffected.
        mvc.perform(post("/api/auth/logout-all"))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/auth/logout-all"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"));
        mvc.perform(post("/api/auth/refresh").contentType("application/json")
                        .content("{\"refreshToken\":\"" + VALID_TOKEN + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void bindsLogoutLimitPropertiesAndRejectsNonPositiveValues() {
        var runner = new ApplicationContextRunner().withUserConfiguration(AuthRateLimitConfig.class);
        runner.withPropertyValues(
                "moneylens.auth.rate-limit.logout-limit=9",
                "moneylens.auth.rate-limit.logout-all-limit=4").run(context -> {
            assertNull(context.getStartupFailure());
            var props = context.getBean(AuthRateLimitProperties.class);
            assertEquals(9, props.logoutLimit());
            assertEquals(4, props.logoutAllLimit());
        });
        runner.withPropertyValues("moneylens.auth.rate-limit.logout-limit=0")
                .run(context -> assertNotNull(context.getStartupFailure()));
        runner.withPropertyValues("moneylens.auth.rate-limit.logout-all-limit=0")
                .run(context -> assertNotNull(context.getStartupFailure()));
    }

    @Test
    void logoutAllRejectsNullOrMalformedJwtClaimsWithoutTouchingRevocationService() {
        var users = mock(UserRepository.class);
        var jwtSvc = mock(JwtService.class);
        var loginSvc = mock(SessionLoginService.class);
        var rotSvc = mock(RefreshTokenRotationService.class);
        var revSvc = mock(SessionRevocationService.class);
        var authSvc = new AuthService(users, jwtSvc, 30, new SessionMode(true),
                providerOf(loginSvc), providerOf(rotSvc), providerOf(revSvc));

        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> authSvc.logoutAll(null)).getStatusCode());

        Jwt missingSid = Jwt.withTokenValue("t").header("alg", "HS256").subject("7")
                .claim("auth_version", 0L).build();
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> authSvc.logoutAll(missingSid)).getStatusCode());

        Jwt badSub = Jwt.withTokenValue("t").header("alg", "HS256").subject("0")
                .claim("sid", SessionIdCodec.encode(new byte[16])).claim("auth_version", 0L).build();
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> authSvc.logoutAll(badSub)).getStatusCode());

        Jwt badSid = Jwt.withTokenValue("t").header("alg", "HS256").subject("7")
                .claim("sid", "not-valid-sid").claim("auth_version", 0L).build();
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> authSvc.logoutAll(badSid)).getStatusCode());

        Jwt stringVersion = Jwt.withTokenValue("t").header("alg", "HS256").subject("7")
                .claim("sid", SessionIdCodec.encode(new byte[16])).claim("auth_version", "0").build();
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> authSvc.logoutAll(stringVersion)).getStatusCode());

        verifyNoInteractions(revSvc);
    }

    @Test
    void legacyModeOffRejectsLogoutAndLogoutAllWithoutTouchingDatabase() {
        var users = mock(UserRepository.class);
        var jwtSvc = mock(JwtService.class);
        var legacy = new AuthService(users, jwtSvc, 30);

        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> legacy.logout(new LogoutRequest(VALID_TOKEN))).getStatusCode());
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "HS256").subject("7")
                .claim("sid", SessionIdCodec.encode(new byte[16])).claim("auth_version", 0L).build();
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                () -> legacy.logoutAll(jwt)).getStatusCode());
        verifyNoInteractions(users, jwtSvc);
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
    void legacyOffSpringWebAllowsLoginAndRejectsLogoutAndLogoutAllWith401() {
        new WebApplicationContextRunner()
                .withUserConfiguration(LegacyOffWebConfig.class)
                .withPropertyValues(
                        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                        "moneylens.jwt.issuer=moneylens-backend",
                        "moneylens.jwt.access-token-minutes=30")
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    MockMvc wired = MockMvcBuilders.webAppContextSetup(context)
                            .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                            .build();
                    String loginBody = wired.perform(post("/api/auth/login").contentType("application/json")
                                    .content("{\"email\":\"legacy@example.com\",\"password\":\"Password123!\"}"))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.accessToken").isString())
                            .andExpect(jsonPath("$.refreshToken").doesNotExist())
                            .andReturn().getResponse().getContentAsString();

                    String legacyJwt = new tools.jackson.databind.ObjectMapper()
                            .readTree(loginBody).get("accessToken").asText();

                    wired.perform(post("/api/auth/logout").contentType("application/json")
                                    .content("{\"refreshToken\":\"" + VALID_TOKEN + "\"}"))
                            .andExpect(status().isUnauthorized())
                            .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                            .andExpect(jsonPath("$.path").value("/api/auth/logout"));

                    wired.perform(post("/api/auth/logout-all")
                                    .header("Authorization", "Bearer " + legacyJwt))
                            .andExpect(status().isUnauthorized())
                            .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                            .andExpect(jsonPath("$.path").value("/api/auth/logout-all"));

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
