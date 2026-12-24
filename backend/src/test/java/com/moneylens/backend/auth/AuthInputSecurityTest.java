package com.moneylens.backend.auth;

import com.moneylens.backend.auth.dto.*;
import com.moneylens.backend.auth.ratelimit.*;
import com.moneylens.backend.auth.security.*;
import com.moneylens.backend.user.UserRepository;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AuthInputSecurityTest {
    private final AuthService service = mock(AuthService.class);
    private MockMvc mvc;
    private static final String PASSWORD = "SecretPassword123";
    private static final String SENSITIVE = "SQL SELECT password_hash FROM users " + PASSWORD
            + " $2a$12$hash-marker eyJhbGciOiJIUzI1NiJ9.secret.signature java.sql.SQLException";

    @RestController
    static class OtherController {
        @PostMapping("/api/other")
        String other(@RequestBody String body) { return "unchanged"; }
    }

    @BeforeEach
    void setup() {
        when(service.login(any())).thenReturn(
                new LoginResponse(7, "Test", "test@example.com", "token", "Bearer", 1800));
        when(service.register(any())).thenReturn(new RegisterResponse(7, "Test", "test@example.com"));
        configure(1000, 1000);
    }

    private void configure(int loginLimit, int registerLimit) {
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(service), new OtherController())
                .setControllerAdvice(new AuthRequestBodyAdvice(), new AuthExceptionHandler())
                .addInterceptors(new AuthRateLimitInterceptor(new AuthRateLimitProperties(
                        loginLimit, registerLimit, Duration.ofSeconds(60), 10000))).build();
    }

    private static String json(String operation, String email, String password) {
        return (operation.equals("register") ? "{\"fullName\":\"Test\"," : "{")
                + "\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private MockHttpServletRequestBuilder request(String operation, String body) {
        return post("/api/auth/" + operation).contentType("application/json")
                .characterEncoding(StandardCharsets.UTF_8).content(body);
    }

    private void safeError(String operation, String body, int expected) throws Exception {
        var response = mvc.perform(request(operation, body).param("trace", "true")
                        .param("message", "true"))
                .andExpect(status().is(expected))
                .andExpect(jsonPath("$.status").value(expected))
                .andExpect(jsonPath("$.message").doesNotExist())
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andExpect(jsonPath("$.exception").doesNotExist())
                .andExpect(jsonPath("$.errors").doesNotExist())
                .andReturn().getResponse();
        String result = response.getContentAsString();
        for (String marker : new String[]{PASSWORD, "password", "password_hash", "$2a$", "eyJhb",
                "SELECT", "SQLException", "signature", "stackTrace"}) {
            assertFalse(result.contains(marker), result);
        }
    }

    @Test
    void emailBoundaryIs150CharactersForBothEndpoints() throws Exception {
        String email150 = "a".repeat(63) + "@" + "b".repeat(63) + "." + "c".repeat(19) + ".co";
        assertEquals(150, email150.length());
        for (String operation : new String[]{"login", "register"}) {
            mvc.perform(request(operation, json(operation, email150, PASSWORD)))
                    .andExpect(status().is(operation.equals("login") ? 200 : 201));
            safeError(operation, json(operation, "a" + email150, PASSWORD), 400);
        }
        verify(service, times(1)).login(any());
        verify(service, times(1)).register(any());
    }

    @Test
    void rejectsLongAsciiPasswordsAndAppliesMinimumOnlyToRegistration() throws Exception {
        for (String operation : new String[]{"login", "register"}) {
            safeError(operation, json(operation, "test@example.com", "a".repeat(73)), 400);
            mvc.perform(request(operation, json(operation, "test@example.com", "a".repeat(72))))
                    .andExpect(status().is(operation.equals("login") ? 200 : 201));
        }
        safeError("register", json("register", "test@example.com", "a".repeat(7)), 400);
        when(service.login(any())).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, SENSITIVE));
        for (String password : new String[]{"x", "1234567", "é".repeat(7)}) {
            safeError("login", json("login", "test@example.com", password), 401);
        }
        verify(service, times(4)).login(any());
        verify(service).register(any());
    }

    @Test
    void blankOrMissingLoginInputReturns400BeforeService() throws Exception {
        for (String password : new String[]{"", "   "}) {
            safeError("login", json("login", "test@example.com", password), 400);
        }
        safeError("login", "{\"email\":\"test@example.com\"}", 400);
        safeError("login", "{\"email\":\"test@example.com\",\"password\":null}", 400);
        safeError("login", json("login", "", PASSWORD), 400);
        safeError("login", json("login", "invalid-email", PASSWORD), 400);
        verifyNoInteractions(service);
    }

    @Test
    void unicodePasswordsAreLimitedByUtf8BytesWithoutTruncation() throws Exception {
        for (String operation : new String[]{"login", "register"}) {
            for (String password : new String[]{"é".repeat(36), "😀".repeat(18)}) {
                assertEquals(72, password.getBytes(StandardCharsets.UTF_8).length);
                mvc.perform(request(operation, json(operation, "test@example.com", password)))
                        .andExpect(status().is(operation.equals("login") ? 200 : 201));
                safeError(operation, json(operation, "test@example.com", password + "a"), 400);
            }
        }
        safeError("register", json("register", "test@example.com", "é".repeat(7)), 400);
        verify(service, times(2)).login(any());
        verify(service, times(2)).register(any());
    }

    @Test
    void rejectsLongRegistrationName() throws Exception {
        safeError("register", json("register", "test@example.com", PASSWORD)
                .replace("\"Test\"", "\"" + "a".repeat(121) + "\""), 400);
        verifyNoInteractions(service);
    }

    @Test
    void boundsBodyBeforeParsingIncludingIgnoredFields() throws Exception {
        for (String operation : new String[]{"login", "register"}) {
            String body = json(operation, "test@example.com", PASSWORD);
            body = body.substring(0, body.length() - 1) + ",\"ignored\":\"" + "a".repeat(8192) + "\"}";
            safeError(operation, body, 400);
        }
        verifyNoInteractions(service);
    }

    @Test
    void acceptsBodyExactlyAtByteLimit() throws Exception {
        for (String operation : new String[]{"login", "register"}) {
            String body = json(operation, "test@example.com", PASSWORD);
            body += " ".repeat(AuthRequestBodyAdvice.MAX_BODY_BYTES - body.length());
            mvc.perform(request(operation, body))
                    .andExpect(status().is(operation.equals("login") ? 200 : 201));
            safeError(operation, body + " ", 400);
        }
    }

    @Test
    void streamingBodyWithoutContentLengthIsReadOnlyUpToLimitPlusOne() throws Exception {
        var readCount = new AtomicInteger();
        InputStream unbounded = new InputStream() {
            @Override public int read() { readCount.incrementAndGet(); return 'x'; }
            @Override public int read(byte[] bytes, int offset, int length) {
                Arrays.fill(bytes, offset, offset + length, (byte) 'x');
                readCount.addAndGet(length);
                return length;
            }
        };
        var message = new MockHttpInputMessage(unbounded);
        var parameter = new MethodParameter(AuthController.class.getMethod("login", LoginRequest.class), 0);
        var error = assertThrows(ResponseStatusException.class, () -> new AuthRequestBodyAdvice()
                .beforeBodyRead(message, parameter, LoginRequest.class, null));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
        assertEquals(AuthRequestBodyAdvice.MAX_BODY_BYTES + 1, readCount.get());
    }

    @Test
    void declaredOversizedBodyIsRejectedWithoutReadingStream() throws Exception {
        var message = new MockHttpInputMessage(new InputStream() {
            @Override public int read() { throw new AssertionError("Body must not be read"); }
        });
        message.getHeaders().setContentLength(AuthRequestBodyAdvice.MAX_BODY_BYTES + 1);
        var parameter = new MethodParameter(AuthController.class.getMethod("login", LoginRequest.class), 0);
        var error = assertThrows(ResponseStatusException.class, () -> new AuthRequestBodyAdvice()
                .beforeBodyRead(message, parameter, LoginRequest.class, null));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
    }

    @Test
    void malformedJsonAndWrongTypesReturnSanitized400() throws Exception {
        for (String operation : new String[]{"login", "register"}) {
            safeError(operation, "{\"password\":\"" + PASSWORD + "\",", 400);
            safeError(operation, "{\"email\":{},\"password\":\"" + PASSWORD + "\"}", 400);
            safeError(operation, "", 400);
        }
        verifyNoInteractions(service);
    }

    @Test
    void validationErrorsNeverEchoRejectedFields() throws Exception {
        for (String operation : new String[]{"login", "register"}) {
            safeError(operation, json(operation, SENSITIVE, PASSWORD), 400);
        }
        verifyNoInteractions(service);
    }

    @Test
    void unauthorizedAndConflictKeepStatusWithoutExceptionReasons() throws Exception {
        when(service.login(any())).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, SENSITIVE));
        when(service.register(any())).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, SENSITIVE));
        safeError("login", json("login", "test@example.com", PASSWORD), 401);
        safeError("register", json("register", "test@example.com", PASSWORD), 409);
    }

    @Test
    void databaseAndUnexpectedFailuresNeverExposeDetails() throws Exception {
        when(service.login(any())).thenThrow(new org.springframework.jdbc.CannotGetJdbcConnectionException(
                SENSITIVE, new java.sql.SQLException(SENSITIVE)));
        when(service.register(any())).thenThrow(new IllegalStateException(SENSITIVE));
        safeError("login", json("login", "test@example.com", PASSWORD), 500);
        safeError("register", json("register", "test@example.com", PASSWORD), 500);
    }

    @Test
    void failedInputStillConsumesRateBudgetAnd429TakesPrecedence() throws Exception {
        configure(2, 1);
        safeError("login", " ".repeat(8193), 400);
        safeError("login", "{", 400);
        mvc.perform(request("login", json("login", "test@example.com", PASSWORD)))
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "60"))
                .andExpect(content().json("{\"status\":429,\"error\":\"Too Many Requests\"}"));
        mvc.perform(request("register", json("register", "test@example.com", PASSWORD)))
                .andExpect(status().isCreated());
        mvc.perform(request("register", " ".repeat(8193)))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        verify(service, never()).login(any());
        verify(service).register(any());
    }

    @Test
    void bodyLimitDoesNotApplyOutsideAuth() throws Exception {
        mvc.perform(post("/api/other").contentType("text/plain").content("a".repeat(10000)))
                .andExpect(status().isOk()).andExpect(content().string("unchanged"));
    }

    @Test
    void serviceRejectsOver72BytesBeforeDatabaseOrHashingAndRoundTripsUnicodeAtBoundary() {
        var users = mock(UserRepository.class);
        var jwt = mock(JwtService.class);
        var actual = new AuthService(users, jwt, 30);
        String password72 = "😀".repeat(18);
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> actual.login(new LoginRequest("test@example.com", password72 + "a"))).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> actual.register(new RegisterRequest("Test", "test@example.com", password72 + "a")))
                .getStatusCode());
        verifyNoInteractions(users, jwt);
        when(users.createLocalUser(eq("Test"), eq("test@example.com"), anyString())).thenReturn(7L);
        actual.register(new RegisterRequest("Test", "test@example.com", password72));
        var hash = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(users).createLocalUser(eq("Test"), eq("test@example.com"), hash.capture());
        assertTrue(new BCryptPasswordEncoder().matches(password72, hash.getValue()));
        when(users.findLocalUserByEmail("test@example.com")).thenReturn(Optional.of(
                new UserRepository.LocalUser(7, "Test", "test@example.com", hash.getValue(), "ACTIVE")));
        when(jwt.generateAccessToken(7)).thenReturn("test-token");
        assertEquals("test-token", actual.login(new LoginRequest("test@example.com", password72)).accessToken());
    }

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    @org.springframework.web.servlet.config.annotation.EnableWebMvc
    @org.springframework.context.annotation.Import({AuthRateLimitConfig.class,
            AuthRequestBodyAdvice.class, AuthExceptionHandler.class})
    static class MvcConfiguration {
        @org.springframework.context.annotation.Bean
        AuthController authController() { return new AuthController(mock(AuthService.class)); }
    }

    @Test
    void fallbackErrorEndpointHidesSensitiveDetailsEvenWithDebugQueryParameters() {
        new org.springframework.boot.test.context.runner.WebApplicationContextRunner()
                .withUserConfiguration(MvcConfiguration.class)
                .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                        org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration.class,
                        org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration.class))
                .withInitializer(context -> {
                    try {
                        context.getEnvironment().getPropertySources().addLast(
                                new org.springframework.core.io.support.ResourcePropertySource(
                                        "file:src/main/resources/application.properties"));
                    } catch (java.io.IOException exception) {
                        throw new IllegalStateException(exception);
                    }
                })
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    var properties = context.getBean(org.springframework.boot.autoconfigure.web.WebProperties.class)
                            .getError();
                    assertEquals(org.springframework.boot.autoconfigure.web.ErrorProperties.IncludeAttribute.NEVER,
                            properties.getIncludeMessage());
                    assertEquals(org.springframework.boot.autoconfigure.web.ErrorProperties.IncludeAttribute.NEVER,
                            properties.getIncludeStacktrace());
                    assertEquals(org.springframework.boot.autoconfigure.web.ErrorProperties.IncludeAttribute.NEVER,
                            properties.getIncludeBindingErrors());
                    assertFalse(properties.isIncludeException());
                    var response = MockMvcBuilders.webAppContextSetup(context).build()
                            .perform(get("/error").accept("application/json")
                                    .param("trace", "true").param("message", "true").param("errors", "true")
                                    .requestAttr(jakarta.servlet.RequestDispatcher.ERROR_STATUS_CODE, 500)
                                    .requestAttr(jakarta.servlet.RequestDispatcher.ERROR_EXCEPTION,
                                            new IllegalStateException(SENSITIVE))
                                    .requestAttr(jakarta.servlet.RequestDispatcher.ERROR_MESSAGE, SENSITIVE)
                                    .requestAttr(jakarta.servlet.RequestDispatcher.ERROR_REQUEST_URI, "/api/auth/login"))
                            .andExpect(status().isInternalServerError())
                            .andExpect(jsonPath("$.message").doesNotExist())
                            .andExpect(jsonPath("$.trace").doesNotExist())
                            .andExpect(jsonPath("$.exception").doesNotExist())
                            .andExpect(jsonPath("$.errors").doesNotExist())
                            .andReturn().getResponse();
                    assertFalse(response.getContentAsString().contains(PASSWORD));
                    assertFalse(response.getContentAsString().contains("SELECT"));
                });
    }

    @Test
    void mvcWiringAppliesAdviceAfterExistingRateLimiter() {
        new org.springframework.boot.test.context.runner.WebApplicationContextRunner()
                .withUserConfiguration(MvcConfiguration.class)
                .withPropertyValues("moneylens.auth.rate-limit.login-limit=1")
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    var wired = MockMvcBuilders.webAppContextSetup(context).build();
                    wired.perform(request("login", " ".repeat(8193)))
                            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(400));
                    wired.perform(request("login", "{"))
                            .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
                });
    }

    @Test
    void otpAndPasswordResetExposeSafeMessagesOnlyOnClientAndServiceUnavailableErrors() throws Exception {
        var otpService = mock(com.moneylens.backend.auth.otp.RegistrationOtpService.class);
        var resetService = mock(com.moneylens.backend.auth.passwordreset.PasswordResetService.class);
        var otpMvc = MockMvcBuilders.standaloneSetup(
                        new AuthController(service, otpService, resetService, new org.springframework.mock.env.MockEnvironment()))
                .setControllerAdvice(new AuthRequestBodyAdvice(), new AuthExceptionHandler())
                .build();

        when(otpService.verifyRegistration(any())).thenThrow(
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ma xac thuc khong chinh xac. Ban con 4 lan thu."));
        otpMvc.perform(request("register/verify", "{\"registrationId\":\"11111111-2222-3333-4444-555555555555\",\"otp\":\"123456\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Ma xac thuc khong chinh xac. Ban con 4 lan thu."))
                .andExpect(jsonPath("$.path").value("/api/auth/register/verify"));

        when(otpService.resendOtp(any())).thenThrow(
                new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Vui long doi 42 giay truoc khi yeu cau gui lai ma"));
        otpMvc.perform(request("register/resend", "{\"registrationId\":\"11111111-2222-3333-4444-555555555555\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("Vui long doi 42 giay truoc khi yeu cau gui lai ma"));

        when(resetService.requestReset(any())).thenThrow(
                new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Không thể gửi email xác thực. Vui lòng thử lại sau."));
        otpMvc.perform(request("password-reset/request", "{\"email\":\"user@example.com\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("Không thể gửi email xác thực. Vui lòng thử lại sau."));

        otpMvc.perform(request("password-reset/request", "{\"email\":\"not-an-email\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").isNotEmpty());

        when(otpService.requestRegistration(any())).thenThrow(new IllegalStateException(SENSITIVE));
        var errResp = otpMvc.perform(request("register/request",
                        "{\"fullName\":\"Test\",\"email\":\"user@example.com\",\"password\":\"Secret123!\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").doesNotExist())
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertFalse(errResp.contains(PASSWORD));
        assertFalse(errResp.contains("SELECT"));
    }
}
