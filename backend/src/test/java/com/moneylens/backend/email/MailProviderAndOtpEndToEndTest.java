package com.moneylens.backend.email;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.moneylens.backend.auth.AuthController;
import com.moneylens.backend.auth.AuthService;
import com.moneylens.backend.auth.JwtService;
import com.moneylens.backend.auth.otp.*;
import com.moneylens.backend.auth.passwordreset.*;
import com.moneylens.backend.auth.ratelimit.AuthRateLimitInterceptor;
import com.moneylens.backend.auth.ratelimit.AuthRateLimitProperties;
import com.moneylens.backend.auth.ratelimit.EmailOtpRateLimiter;
import com.moneylens.backend.auth.security.AuthExceptionHandler;
import com.moneylens.backend.auth.security.AuthRequestBodyAdvice;
import com.moneylens.backend.user.UserRepository;
import com.sun.net.httpserver.HttpServer;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import javax.sql.DataSource;
import java.io.*;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies MAIL_PROVIDER switching (smtp / resend / disabled), ResendEmailSender,
 * per-email + per-IP rate limiting, and all 10 OTP registration & password reset scenarios
 * over real Jakarta Mail STARTTLS+AUTH against a local loopback FakeSmtpServer.
 */
class MailProviderAndOtpEndToEndTest {

    private static final Pattern OTP_EXTRACT_PATTERN =
            Pattern.compile("(?s).*Mã xác thực \\(OTP\\) của bạn là: ([0-9]{6}).*");

    private static final String SMTP_USER = "sender@gmail.com";
    private static final String SMTP_PASS = "test-google-app-pass-16ch";
    private static final String RESEND_KEY = "re_test_secret_api_key_12345";
    private static final String OTP_HMAC_SECRET = "otp-hmac-secret-at-least-32-bytes-long-001";
    private static final String RESET_HMAC_SECRET = "reset-hmac-secret-at-least-32-bytes-long-002";

    @TempDir
    Path tempDir;

    private final ObjectMapper json = new ObjectMapper();
    private ListAppender<ILoggingEvent> smtpLogAppender;
    private ListAppender<ILoggingEvent> resendLogAppender;
    private Logger smtpLogger;
    private Logger resendLogger;

    @BeforeEach
    void attachLogAppenders() {
        smtpLogger = (Logger) LoggerFactory.getLogger(SmtpEmailSender.class);
        resendLogger = (Logger) LoggerFactory.getLogger(ResendEmailSender.class);
        smtpLogAppender = new ListAppender<>();
        resendLogAppender = new ListAppender<>();
        smtpLogAppender.start();
        resendLogAppender.start();
        smtpLogger.addAppender(smtpLogAppender);
        resendLogger.addAppender(resendLogAppender);
    }

    @AfterEach
    void detachLogAppenders() {
        if (smtpLogger != null && smtpLogAppender != null) {
            smtpLogger.detachAppender(smtpLogAppender);
            smtpLogAppender.stop();
        }
        if (resendLogger != null && resendLogAppender != null) {
            resendLogger.detachAppender(resendLogAppender);
            resendLogAppender.stop();
        }
    }

    // =========================================================================
    // MAIL_PROVIDER SWITCHING & RESEND RETAINED PROVIDER TESTS
    // =========================================================================

    @Test
    void mailProviderEnvironmentVariableSwitchesBetweenSmtpResendAndDisabled() {
        EmailConfig config = new EmailConfig();

        // MAIL_PROVIDER=smtp overrides application.properties default "disabled"
        MockEnvironment smtpEnv = new MockEnvironment();
        smtpEnv.setProperty("MAIL_PROVIDER", "smtp");
        smtpEnv.setProperty("moneylens.email.smtp.host", "smtp.gmail.com");
        smtpEnv.setProperty("moneylens.email.smtp.port", "587");
        smtpEnv.setProperty("moneylens.email.smtp.username", SMTP_USER);
        smtpEnv.setProperty("moneylens.email.smtp.password", SMTP_PASS);
        smtpEnv.setProperty("moneylens.email.smtp.from-address", SMTP_USER);
        EmailSender smtpSender = config.emailSender("disabled", false, smtpEnv, emptyProvider());
        assertInstanceOf(SmtpEmailSender.class, smtpSender);

        // MAIL_PROVIDER=resend switches to ResendEmailSender
        MockEnvironment resendEnv = new MockEnvironment();
        resendEnv.setProperty("MAIL_PROVIDER", "resend");
        resendEnv.setProperty("RESEND_API_KEY", RESEND_KEY);
        resendEnv.setProperty("RESEND_FROM_EMAIL", "onboarding@resend.dev");
        EmailSender resendSender = config.emailSender("disabled", false, resendEnv, emptyProvider());
        assertInstanceOf(ResendEmailSender.class, resendSender);

        // Inlined test override wins over MAIL_PROVIDER
        MockEnvironment testOverrideEnv = new MockEnvironment();
        testOverrideEnv.setProperty("MAIL_PROVIDER", "smtp");
        testOverrideEnv.getPropertySources().addFirst(
                new MapPropertySource("Inlined Test Properties", Map.of("moneylens.email.provider", "disabled"))
        );
        EmailSender disabledSender = config.emailSender("disabled", false, testOverrideEnv, emptyProvider());
        assertInstanceOf(DisabledEmailSender.class, disabledSender);
    }

    @Test
    void resendEmailSenderSendsAndHandlesDomainRestrictionFailureWithoutLeakingSecrets() throws Exception {
        List<String> capturedBodies = Collections.synchronizedList(new ArrayList<>());
        List<String> capturedAuthHeaders = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger responseStatus = new AtomicInteger(200);

        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/emails", exchange -> {
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            capturedBodies.add(new String(reqBytes, StandardCharsets.UTF_8));
            capturedAuthHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
            int status = responseStatus.get();
            byte[] respBytes = status == 200
                    ? "{\"id\":\"email_123\"}".getBytes(StandardCharsets.UTF_8)
                    : "{\"message\":\"You can only send testing emails to your own email address\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, respBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(respBytes);
            }
        });
        server.start();
        try {
            ResendEmailProperties props = new ResendEmailProperties();
            props.setApiKey(RESEND_KEY);
            props.setFromAddress("onboarding@resend.dev");
            props.setFromName("MoneyLens");
            props.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());

            ResendEmailSender sender = new ResendEmailSender(props);
            EmailTemplateService templates = new EmailTemplateService();
            EmailMessage msg = templates.renderRegistrationOtp(
                    EmailRecipient.of("usera@gmail.com", "User A"),
                    "492817",
                    Duration.ofMinutes(5)
            );

            sender.send(msg);
            assertEquals(1, capturedBodies.size());
            assertEquals("Bearer " + RESEND_KEY, capturedAuthHeaders.get(0));
            JsonNode payload = json.readTree(capturedBodies.get(0));
            assertEquals("usera@gmail.com", payload.get("to").get(0).asText());
            assertTrue(payload.get("text").asText().contains("492817"));

            // Simulate Resend domain-unverified 403 rejection
            responseStatus.set(403);
            EmailDeliveryException ex = assertThrows(EmailDeliveryException.class, () -> sender.send(msg));
            assertTrue(ex.getMessage().contains("AUTHENTICATION_OR_DOMAIN_FAILED"));
            assertFalse(ex.getMessage().contains(RESEND_KEY));
            assertFalse(ex.getMessage().contains("492817"));
            assertLogsClean("492817", "usera@gmail.com");
        } finally {
            server.stop(0);
        }
    }

    // =========================================================================
    // PER-EMAIL + PER-IP RATE LIMITING
    // =========================================================================

    @Test
    void emailOtpRateLimiterEnforcesPerEmailBudgetAcrossDifferentIps() {
        AuthRateLimitProperties props = new AuthRateLimitProperties(
                10, 5, 20, 20, 10, Duration.ofSeconds(60), 1000, 2, Duration.ofMinutes(15)
        );
        AtomicLong clockNanos = new AtomicLong(1_000_000_000L);
        EmailOtpRateLimiter limiter = new EmailOtpRateLimiter(props, clockNanos::get);

        // 2 requests allowed for target@gmail.com on REGISTRATION_OTP
        limiter.checkAndAcquire("Target@Gmail.com", "REGISTRATION_OTP");
        limiter.checkAndAcquire("target@gmail.com", "REGISTRATION_OTP");

        // 3rd request blocked even from different caller IP
        ResponseStatusException blocked = assertThrows(ResponseStatusException.class,
                () -> limiter.checkAndAcquire("target@gmail.com", "REGISTRATION_OTP"));
        assertEquals(429, blocked.getStatusCode().value());

        // Different email and different purpose remain unaffected
        assertDoesNotThrow(() -> limiter.checkAndAcquire("other@gmail.com", "REGISTRATION_OTP"));
        assertDoesNotThrow(() -> limiter.checkAndAcquire("target@gmail.com", "PASSWORD_RESET_OTP"));

        // After 15m window elapses, budget resets
        clockNanos.addAndGet(Duration.ofMinutes(15).toNanos() + 1);
        assertDoesNotThrow(() -> limiter.checkAndAcquire("target@gmail.com", "REGISTRATION_OTP"));
    }

    @Test
    void rateLimitingEnforcesBothEmailAndIpLimitsAcrossHttpEndpoints() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();
        try (FakeSmtpServer smtpServer = new FakeSmtpServer(FakeSmtpMode.STARTTLS_AUTH, tls.serverContext())) {
            smtpServer.start();
            TestHarness h = new TestHarness(smtpServer.port(), tls.clientTrustFactory(), 3, 2);

            String targetEmail = "ratelimit-target@gmail.com";
            // Per-email limit = 2 across rotating IPs
            postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "Target", "email", targetEmail, "password", "Password123!"), "10.1.0.1", 200);
            postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "Target", "email", targetEmail, "password", "Password123!"), "10.1.0.2", 200);
            postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "Target", "email", targetEmail, "password", "Password123!"), "10.1.0.3", 429);

            // Per-IP limit = 3 across distinct emails on the same IP
            postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "One", "email", "ip-1@gmail.com", "password", "Password123!"), "10.2.0.1", 200);
            postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "Two", "email", "ip-2@gmail.com", "password", "Password123!"), "10.2.0.1", 200);
            postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "Three", "email", "ip-3@gmail.com", "password", "Password123!"), "10.2.0.1", 200);
            postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "Four", "email", "ip-4@gmail.com", "password", "Password123!"), "10.2.0.1", 429);
        }
    }

    // =========================================================================
    // 10 END-TO-END SCENARIOS WITH REAL GMAIL-COMPATIBLE SMTP (STARTTLS+AUTH)
    // =========================================================================

    @Test
    void scenarios1To4_RegisterGmailA_B_C_AndVerifyCorrectOtpThenLogin() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();
        try (FakeSmtpServer smtpServer = new FakeSmtpServer(FakeSmtpMode.STARTTLS_AUTH, tls.serverContext())) {
            smtpServer.start();
            TestHarness h = new TestHarness(smtpServer, tls.clientTrustFactory(), 20);

            String gmailA = "gmail.a.user@gmail.com";
            String gmailB = "gmail.b.user@gmail.com";
            String gmailC = "gmail.c.user@gmail.com";

            // 1. Register with Gmail A
            JsonNode respA = postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "User A", "email", gmailA, "password", "PasswordA123!"), "10.0.0.1", 200);
            String regIdA = respA.get("registrationId").asText();

            // 2. Register with Gmail B
            JsonNode respB = postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "User B", "email", gmailB, "password", "PasswordB123!"), "10.0.0.2", 200);
            String regIdB = respB.get("registrationId").asText();

            // 3. Register with Gmail C
            JsonNode respC = postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "User C", "email", gmailC, "password", "PasswordC123!"), "10.0.0.3", 200);
            String regIdC = respC.get("registrationId").asText();

            assertEquals(3, smtpServer.capturedMessages().size());
            assertTrue(smtpServer.wasTlsUpgraded());
            assertEquals(SMTP_USER, smtpServer.lastAuthenticatedUser());
            assertEquals(SMTP_PASS, smtpServer.lastAuthenticatedPassword());

            // Verify recipient addresses match each registered Gmail and are NOT hardcoded
            assertEquals(List.of("<" + gmailA + ">"), smtpServer.capturedMessages().get(0).rcptTo());
            assertEquals(List.of("<" + gmailB + ">"), smtpServer.capturedMessages().get(1).rcptTo());
            assertEquals(List.of("<" + gmailC + ">"), smtpServer.capturedMessages().get(2).rcptTo());

            // Verify OTP stored in DB is HMAC-SHA256 (32 bytes) and NOT plaintext
            String otpA = extractOtpFromSmtp(smtpServer.capturedMessages().get(0).rawBytes(), gmailA);
            String otpB = extractOtpFromSmtp(smtpServer.capturedMessages().get(1).rawBytes(), gmailB);
            String otpC = extractOtpFromSmtp(smtpServer.capturedMessages().get(2).rawBytes(), gmailC);
            assertNotEquals(regIdA, regIdB);
            assertNotEquals(regIdB, regIdC);

            PendingRegistration pendingA = h.pendingStore.get(regIdA);
            assertNotNull(pendingA);
            assertEquals(32, pendingA.otpHash().length);
            assertFalse(Arrays.equals(otpA.getBytes(StandardCharsets.UTF_8), pendingA.otpHash()));

            // Unverified user cannot log in yet
            h.mvc.perform(post("/api/auth/login")
                            .contentType("application/json")
                            .content(json.writeValueAsString(Map.of("email", gmailA, "password", "PasswordA123!"))))
                    .andExpect(status().isUnauthorized());

            // 4. Verify OTP for A, B, C and login
            JsonNode verifyA = postJson(h.mvc, "/api/auth/register/verify",
                    Map.of("registrationId", regIdA, "otp", otpA), "10.0.0.1", 200);
            assertEquals("VERIFIED", verifyA.get("status").asText());
            assertEquals(gmailA, verifyA.get("email").asText());

            JsonNode verifyB = postJson(h.mvc, "/api/auth/register/verify",
                    Map.of("registrationId", regIdB, "otp", otpB), "10.0.0.2", 200);
            assertEquals("VERIFIED", verifyB.get("status").asText());

            JsonNode verifyC = postJson(h.mvc, "/api/auth/register/verify",
                    Map.of("registrationId", regIdC, "otp", otpC), "10.0.0.3", 200);
            assertEquals("VERIFIED", verifyC.get("status").asText());

            assertEquals(3, h.usersByEmail.size());

            // Login succeeds with real JWT
            JsonNode loginA = postJson(h.mvc, "/api/auth/login",
                    Map.of("email", gmailA, "password", "PasswordA123!"), "10.0.0.1", 200);
            assertTrue(loginA.hasNonNull("accessToken"));
            assertEquals("Bearer", loginA.get("tokenType").asText());

            assertLogsClean(otpA, otpB, otpC, gmailA, gmailB, gmailC);
        }
    }

    @Test
    void scenario5_WrongOtpIncrementsAttemptsAndLocksAfterFiveTries() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();
        try (FakeSmtpServer smtpServer = new FakeSmtpServer(FakeSmtpMode.STARTTLS_AUTH, tls.serverContext())) {
            smtpServer.start();
            TestHarness h = new TestHarness(smtpServer, tls.clientTrustFactory(), 20);

            String email = "wrong-otp@gmail.com";
            String regId = postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "Wrong Otp User", "email", email, "password", "Password123!"),
                    "10.0.0.10", 200).get("registrationId").asText();

            String realOtp = extractOtpFromSmtp(smtpServer.capturedMessages().get(0).rawBytes(), email);
            String wrongOtp = realOtp.equals("000000") ? "111111" : "000000";

            for (int i = 1; i <= 4; i++) {
                JsonNode err = postJson(h.mvc, "/api/auth/register/verify",
                        Map.of("registrationId", regId, "otp", wrongOtp), "10.0.0.10", 400);
                assertTrue(err.get("message").asText().contains("con " + (5 - i) + " lan thu"));
                assertEquals(i, h.pendingStore.get(regId).attemptCount());
            }

            // 5th wrong attempt locks the request
            JsonNode locked = postJson(h.mvc, "/api/auth/register/verify",
                    Map.of("registrationId", regId, "otp", wrongOtp), "10.0.0.10", 400);
            assertTrue(locked.get("message").asText().contains("bi khoa"));
            assertEquals("LOCKED", h.pendingStore.get(regId).status());

            // Even entering the real OTP after lock fails; account is never created
            postJson(h.mvc, "/api/auth/register/verify",
                    Map.of("registrationId", regId, "otp", realOtp), "10.0.0.10", 400);
            assertTrue(h.usersByEmail.isEmpty());
        }
    }

    @Test
    void scenario6_ExpiredOtpIsRejectedAndAccountNotCreated() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();
        try (FakeSmtpServer smtpServer = new FakeSmtpServer(FakeSmtpMode.STARTTLS_AUTH, tls.serverContext())) {
            smtpServer.start();
            TestHarness h = new TestHarness(smtpServer, tls.clientTrustFactory(), 20);

            String email = "expired-otp@gmail.com";
            String regId = postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "Expired User", "email", email, "password", "Password123!"),
                    "10.0.0.11", 200).get("registrationId").asText();
            String realOtp = extractOtpFromSmtp(smtpServer.capturedMessages().get(0).rawBytes(), email);

            // Simulate 5 minutes + 1 second elapsed
            PendingRegistration current = h.pendingStore.get(regId);
            h.pendingStore.put(regId, new PendingRegistration(
                    current.registrationId(), current.email(), current.fullName(), current.passwordHash(),
                    current.otpHash(), current.purpose(), current.status(), current.attemptCount(),
                    current.maxAttempts(), current.resendCount(), current.maxResends(),
                    current.createdAt().minusSeconds(301), Instant.now().minusSeconds(1),
                    current.cooldownUntil().minusSeconds(301), null
            ));

            JsonNode resp = postJson(h.mvc, "/api/auth/register/verify",
                    Map.of("registrationId", regId, "otp", realOtp), "10.0.0.11", 400);
            assertTrue(resp.get("message").asText().contains("het han"));
            assertTrue(h.usersByEmail.isEmpty());
        }
    }

    @Test
    void scenario7And8_ResendOtpRespects60sCooldownInvalidatesOldOtpAndPreventsReplay() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();
        try (FakeSmtpServer smtpServer = new FakeSmtpServer(FakeSmtpMode.STARTTLS_AUTH, tls.serverContext())) {
            smtpServer.start();
            TestHarness h = new TestHarness(smtpServer, tls.clientTrustFactory(), 20);

            String email = "resend-otp@gmail.com";
            String regId = postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "Resend User", "email", email, "password", "Password123!"),
                    "10.0.0.12", 200).get("registrationId").asText();
            String firstOtp = extractOtpFromSmtp(smtpServer.capturedMessages().get(0).rawBytes(), email);

            // Scenario 7a: Immediate resend within 60s cooldown returns 429
            postJson(h.mvc, "/api/auth/register/resend",
                    Map.of("registrationId", regId), "10.0.0.12", 429);
            assertEquals(1, smtpServer.capturedMessages().size());

            // Advance cooldown past 60s
            PendingRegistration current = h.pendingStore.get(regId);
            h.pendingStore.put(regId, new PendingRegistration(
                    current.registrationId(), current.email(), current.fullName(), current.passwordHash(),
                    current.otpHash(), current.purpose(), current.status(), current.attemptCount(),
                    current.maxAttempts(), current.resendCount(), current.maxResends(),
                    current.createdAt(), current.expiresAt(),
                    Instant.now().minusSeconds(2), null
            ));

            // Scenario 7b: Resend succeeds and sends new OTP
            JsonNode resendResp = postJson(h.mvc, "/api/auth/register/resend",
                    Map.of("registrationId", regId), "10.0.0.12", 200);
            assertEquals(60, resendResp.get("cooldownSeconds").asLong());
            assertEquals(2, smtpServer.capturedMessages().size());

            String secondOtp = extractOtpFromSmtp(smtpServer.capturedMessages().get(1).rawBytes(), email);
            assertNotEquals(firstOtp, secondOtp);

            // Old OTP is invalidated
            postJson(h.mvc, "/api/auth/register/verify",
                    Map.of("registrationId", regId, "otp", firstOtp), "10.0.0.12", 400);
            assertTrue(h.usersByEmail.isEmpty());

            // New OTP succeeds
            postJson(h.mvc, "/api/auth/register/verify",
                    Map.of("registrationId", regId, "otp", secondOtp), "10.0.0.12", 200);
            assertEquals(1, h.usersByEmail.size());

            // Scenario 8: Reusing already-verified OTP fails (single-use)
            postJson(h.mvc, "/api/auth/register/verify",
                    Map.of("registrationId", regId, "otp", secondOtp), "10.0.0.12", 400);
            assertEquals(1, h.usersByEmail.size());
        }
    }

    @Test
    void scenario9_PasswordResetEndToEndOverSmtp() throws Exception {
        TlsMaterial tls = createLoopbackTlsMaterial();
        try (FakeSmtpServer smtpServer = new FakeSmtpServer(FakeSmtpMode.STARTTLS_AUTH, tls.serverContext())) {
            smtpServer.start();
            TestHarness h = new TestHarness(smtpServer, tls.clientTrustFactory(), 20);

            String email = "reset-user@gmail.com";
            String oldPass = "OldPassword123!";
            String newPass = "NewPassword456!";

            // Create and verify user first
            String regId = postJson(h.mvc, "/api/auth/register/request",
                    Map.of("fullName", "Reset User", "email", email, "password", oldPass),
                    "10.0.0.13", 200).get("registrationId").asText();
            String regOtp = extractOtpFromSmtp(smtpServer.capturedMessages().get(0).rawBytes(), email);
            postJson(h.mvc, "/api/auth/register/verify",
                    Map.of("registrationId", regId, "otp", regOtp), "10.0.0.13", 200);

            // Request password reset
            JsonNode resetReq = postJson(h.mvc, "/api/auth/password-reset/request",
                    Map.of("email", email), "10.0.0.13", 200);
            String resetId = resetReq.get("resetId").asText();
            assertEquals(300, resetReq.get("expiresInSeconds").asLong());
            assertEquals(60, resetReq.get("cooldownSeconds").asLong());
            assertEquals(2, smtpServer.capturedMessages().size());

            String resetOtp = extractOtpFromSmtp(smtpServer.capturedMessages().get(1).rawBytes(), email);

            // Cross-purpose check: Registration OTP cannot verify password reset
            postJson(h.mvc, "/api/auth/password-reset/verify",
                    Map.of("resetId", resetId, "otp", regOtp), "10.0.0.13", 400);

            // Verify password reset OTP
            JsonNode resetVerify = postJson(h.mvc, "/api/auth/password-reset/verify",
                    Map.of("resetId", resetId, "otp", resetOtp), "10.0.0.13", 200);
            String resetToken = resetVerify.get("resetToken").asText();
            assertFalse(resetToken.isBlank());

            // Confirm password reset
            JsonNode resetConfirm = postJson(h.mvc, "/api/auth/password-reset/confirm",
                    Map.of("resetId", resetId, "resetToken", resetToken, "newPassword", newPass),
                    "10.0.0.13", 200);
            assertEquals("SUCCESS", resetConfirm.get("status").asText());
            assertEquals(3, smtpServer.capturedMessages().size()); // Security alert sent

            // Reusing reset OTP or resetToken fails
            postJson(h.mvc, "/api/auth/password-reset/verify",
                    Map.of("resetId", resetId, "otp", resetOtp), "10.0.0.13", 400);
            postJson(h.mvc, "/api/auth/password-reset/confirm",
                    Map.of("resetId", resetId, "resetToken", resetToken, "newPassword", "AnotherPass789!"),
                    "10.0.0.13", 400);

            // Old password rejected, new password succeeds
            postJson(h.mvc, "/api/auth/login",
                    Map.of("email", email, "password", oldPass), "10.0.0.13", 401);
            JsonNode newLogin = postJson(h.mvc, "/api/auth/login",
                    Map.of("email", email, "password", newPass), "10.0.0.13", 200);
            assertTrue(newLogin.hasNonNull("accessToken"));
        }
    }

    @Test
    void scenario10_SmtpDisconnectedFailsWith503NeverReturnsSuccessAndExpiresPending() throws Exception {
        int unusedPort;
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            unusedPort = ss.getLocalPort();
        }

        TestHarness h = new TestHarness(unusedPort, 20);
        String email = "offline-smtp@gmail.com";

        JsonNode resp = postJson(h.mvc, "/api/auth/register/request",
                Map.of("fullName", "Offline User", "email", email, "password", "Password123!"),
                "10.0.0.14", 503);

        assertEquals(503, resp.get("status").asInt());
        String msg = resp.get("message").asText();
        assertTrue(msg.contains("Khong the gui email"));
        assertFalse(msg.contains("da duoc gui"));
        assertFalse(msg.contains(SMTP_PASS));
        assertTrue(h.usersByEmail.isEmpty());
        // Pending registration must be explicitly expired when SMTP fails
        assertTrue(h.pendingStore.values().stream().allMatch(p -> "EXPIRED".equals(p.status())));
        assertLogsClean("", email);
    }

    // =========================================================================
    // TEST HARNESS & HELPERS
    // =========================================================================

    private final class TestHarness {
        final MockMvc mvc;
        final Map<String, PendingRegistration> pendingStore = new ConcurrentHashMap<>();
        final Map<String, PasswordResetEntity> resetStore = new ConcurrentHashMap<>();
        final Map<String, UserRepository.LocalUser> usersByEmail = new ConcurrentHashMap<>();
        final Map<Long, UserRepository.LocalUser> usersById = new ConcurrentHashMap<>();
        final AtomicLong userIdSeq = new AtomicLong(1);

        TestHarness(FakeSmtpServer smtpServer, SSLSocketFactory trustFactory, int ipRegisterLimit) {
            this(smtpServer.port(), trustFactory, ipRegisterLimit, 10);
        }

        TestHarness(int smtpPort, int ipRegisterLimit) {
            this(smtpPort, null, ipRegisterLimit, 10);
        }

        TestHarness(int smtpPort, SSLSocketFactory trustFactory, int ipRegisterLimit, int emailOtpLimit) {
            SmtpEmailProperties smtpProps = new SmtpEmailProperties();
            smtpProps.setHost("127.0.0.1");
            smtpProps.setPort(smtpPort);
            smtpProps.setUsername(SMTP_USER);
            smtpProps.setPassword(SMTP_PASS);
            smtpProps.setFromAddress(SMTP_USER);
            smtpProps.setFromName("MoneyLens");
            smtpProps.setAuth(true);
            smtpProps.setStarttls(true);
            smtpProps.setSsl(false);
            smtpProps.setCheckServerIdentity(true);
            smtpProps.setConnectTimeoutMs(1500);
            smtpProps.setReadTimeoutMs(2000);
            smtpProps.setWriteTimeoutMs(2000);

            SmtpEmailSender emailSender = trustFactory != null
                    ? new SmtpEmailSender(smtpProps, trustFactory)
                    : new SmtpEmailSender(smtpProps);
            EmailTemplateService templates = new EmailTemplateService();

            UserRepository userRepo = mock(UserRepository.class);
            when(userRepo.findLocalUserByEmail(anyString())).thenAnswer(inv -> {
                String e = inv.getArgument(0, String.class);
                return Optional.ofNullable(usersByEmail.get(e));
            });
            when(userRepo.findUserSummaryByEmail(anyString())).thenAnswer(inv -> {
                String e = inv.getArgument(0, String.class);
                UserRepository.LocalUser u = usersByEmail.get(e);
                return u == null ? Optional.empty() : Optional.of(
                        new UserRepository.UserSummary(u.userId(), u.fullName(), u.email(), "LOCAL", u.accountStatus())
                );
            });
            when(userRepo.createLocalUser(anyString(), anyString(), anyString())).thenAnswer(inv -> {
                String name = inv.getArgument(0);
                String e = inv.getArgument(1);
                String hash = inv.getArgument(2);
                long id = userIdSeq.getAndIncrement();
                UserRepository.LocalUser u = new UserRepository.LocalUser(id, name, e, hash, "ACTIVE");
                usersByEmail.put(e, u);
                usersById.put(id, u);
                return id;
            });
            when(userRepo.updatePasswordHash(anyLong(), anyString())).thenAnswer(inv -> {
                long id = inv.getArgument(0);
                String newHash = inv.getArgument(1);
                UserRepository.LocalUser existing = usersById.get(id);
                if (existing == null) return false;
                UserRepository.LocalUser updated = new UserRepository.LocalUser(
                        existing.userId(), existing.fullName(), existing.email(), newHash, existing.accountStatus()
                );
                usersById.put(id, updated);
                usersByEmail.put(updated.email(), updated);
                return true;
            });

            PendingRegistrationRepository pendingRepo = mock(PendingRegistrationRepository.class);
            doAnswer(inv -> {
                PendingRegistration p = inv.getArgument(0);
                pendingStore.put(p.registrationId(), p);
                return null;
            }).when(pendingRepo).insert(any());
            when(pendingRepo.findById(anyString())).thenAnswer(inv ->
                    Optional.ofNullable(pendingStore.get(inv.getArgument(0, String.class))));
            doAnswer(inv -> {
                String e = inv.getArgument(0);
                pendingStore.replaceAll((k, v) -> v.email().equals(e) && "PENDING".equals(v.status())
                        ? new PendingRegistration(v.registrationId(), v.email(), v.fullName(), v.passwordHash(),
                                v.otpHash(), v.purpose(), "EXPIRED", v.attemptCount(), v.maxAttempts(),
                                v.resendCount(), v.maxResends(), v.createdAt(), v.expiresAt(),
                                v.cooldownUntil(), v.consumedAt())
                        : v);
                return null;
            }).when(pendingRepo).expirePendingByEmail(anyString());
            when(pendingRepo.recordFailedAttemptAtomic(anyString())).thenAnswer(inv -> {
                String id = inv.getArgument(0);
                PendingRegistration v = pendingStore.get(id);
                if (v == null || !"PENDING".equals(v.status())) {
                    return new PendingRegistrationRepository.FailedAttemptResult(false, 0, 5, true);
                }
                int nextAttempts = v.attemptCount() + 1;
                boolean locked = nextAttempts >= v.maxAttempts();
                pendingStore.put(id, new PendingRegistration(
                        v.registrationId(), v.email(), v.fullName(), v.passwordHash(),
                        v.otpHash(), v.purpose(), locked ? "LOCKED" : "PENDING",
                        nextAttempts, v.maxAttempts(), v.resendCount(), v.maxResends(),
                        v.createdAt(), v.expiresAt(), v.cooldownUntil(), v.consumedAt()
                ));
                return new PendingRegistrationRepository.FailedAttemptResult(true, nextAttempts, v.maxAttempts(), locked);
            });
            when(pendingRepo.consumeAtomic(anyString())).thenAnswer(inv -> {
                String id = inv.getArgument(0);
                PendingRegistration v = pendingStore.get(id);
                Instant now = Instant.now();
                if (v == null || !"PENDING".equals(v.status()) || !v.expiresAt().isAfter(now)
                        || v.attemptCount() >= v.maxAttempts()) {
                    return false;
                }
                pendingStore.put(id, new PendingRegistration(
                        v.registrationId(), v.email(), v.fullName(), v.passwordHash(),
                        v.otpHash(), v.purpose(), "CONSUMED", v.attemptCount(), v.maxAttempts(),
                        v.resendCount(), v.maxResends(), v.createdAt(), v.expiresAt(), v.cooldownUntil(), now
                ));
                return true;
            });
            when(pendingRepo.updateForResendAtomic(anyString(), any(), any(), any(), anyInt())).thenAnswer(inv -> {
                String id = inv.getArgument(0);
                byte[] newHash = inv.getArgument(1);
                Instant newExp = inv.getArgument(2);
                Instant newCool = inv.getArgument(3);
                int expectedResend = inv.getArgument(4);
                PendingRegistration v = pendingStore.get(id);
                Instant now = Instant.now();
                if (v == null || !"PENDING".equals(v.status()) || v.resendCount() != expectedResend
                        || v.resendCount() >= v.maxResends() || v.cooldownUntil().isAfter(now)
                        || !v.expiresAt().isAfter(now)) {
                    return false;
                }
                pendingStore.put(id, new PendingRegistration(
                        v.registrationId(), v.email(), v.fullName(), v.passwordHash(),
                        newHash, v.purpose(), "PENDING", 0, v.maxAttempts(),
                        v.resendCount() + 1, v.maxResends(), v.createdAt(), newExp, newCool, null
                ));
                return true;
            });

            PasswordResetRepository resetRepo = mock(PasswordResetRepository.class);
            doAnswer(inv -> {
                PasswordResetEntity e = inv.getArgument(0);
                resetStore.put(e.resetId(), e);
                return null;
            }).when(resetRepo).insert(any());
            when(resetRepo.findById(anyString())).thenAnswer(inv ->
                    Optional.ofNullable(resetStore.get(inv.getArgument(0, String.class))));
            doAnswer(inv -> {
                String e = inv.getArgument(0);
                resetStore.replaceAll((k, v) -> v.email().equals(e)
                        && ("PENDING".equals(v.status()) || "VERIFIED".equals(v.status()))
                        ? new PasswordResetEntity(v.resetId(), v.userId(), v.email(), v.otpHash(), v.purpose(),
                                "EXPIRED", v.attemptCount(), v.maxAttempts(), v.resendCount(), v.maxResends(),
                                v.resetTokenHash(), v.createdAt(), v.expiresAt(), v.cooldownUntil(), v.consumedAt())
                        : v);
                return null;
            }).when(resetRepo).expirePendingByEmail(anyString());
            when(resetRepo.recordFailedAttemptAtomic(anyString())).thenAnswer(inv -> {
                String id = inv.getArgument(0);
                PasswordResetEntity v = resetStore.get(id);
                if (v == null || !"PENDING".equals(v.status())) {
                    return new PasswordResetRepository.FailedAttemptResult(false, 0, 5, true);
                }
                int nextAttempts = v.attemptCount() + 1;
                boolean locked = nextAttempts >= v.maxAttempts();
                resetStore.put(id, new PasswordResetEntity(
                        v.resetId(), v.userId(), v.email(), v.otpHash(), v.purpose(),
                        locked ? "LOCKED" : "PENDING", nextAttempts, v.maxAttempts(),
                        v.resendCount(), v.maxResends(), v.resetTokenHash(),
                        v.createdAt(), v.expiresAt(), v.cooldownUntil(), v.consumedAt()
                ));
                return new PasswordResetRepository.FailedAttemptResult(true, nextAttempts, v.maxAttempts(), locked);
            });
            when(resetRepo.updateOtpForResend(anyString(), any(), any(), any())).thenAnswer(inv -> {
                String id = inv.getArgument(0);
                byte[] newHash = inv.getArgument(1);
                Instant newCool = inv.getArgument(2);
                Instant newExp = inv.getArgument(3);
                PasswordResetEntity v = resetStore.get(id);
                Instant now = Instant.now();
                if (v == null || !"PENDING".equals(v.status()) || v.resendCount() >= v.maxResends()
                        || v.cooldownUntil().isAfter(now) || !v.expiresAt().isAfter(now)) {
                    return false;
                }
                resetStore.put(id, new PasswordResetEntity(
                        v.resetId(), v.userId(), v.email(), newHash, v.purpose(), "PENDING",
                        0, v.maxAttempts(), v.resendCount() + 1, v.maxResends(), null,
                        v.createdAt(), newExp, newCool, null
                ));
                return true;
            });
            when(resetRepo.markVerifiedAtomic(anyString(), any())).thenAnswer(inv -> {
                String id = inv.getArgument(0);
                byte[] tokenHash = inv.getArgument(1);
                PasswordResetEntity v = resetStore.get(id);
                if (v == null || !"PENDING".equals(v.status()) || !v.expiresAt().isAfter(Instant.now())) {
                    return false;
                }
                resetStore.put(id, new PasswordResetEntity(
                        v.resetId(), v.userId(), v.email(), v.otpHash(), v.purpose(), "VERIFIED",
                        0, v.maxAttempts(), v.resendCount(), v.maxResends(), tokenHash,
                        v.createdAt(), v.expiresAt(), v.cooldownUntil(), null
                ));
                return true;
            });
            when(resetRepo.consumeAtomic(anyString(), any())).thenAnswer(inv -> {
                String id = inv.getArgument(0);
                byte[] tokenHash = inv.getArgument(1);
                PasswordResetEntity v = resetStore.get(id);
                Instant now = Instant.now();
                if (v == null || !"VERIFIED".equals(v.status()) || !Arrays.equals(v.resetTokenHash(), tokenHash)
                        || v.consumedAt() != null || !v.expiresAt().isAfter(now)) {
                    return false;
                }
                resetStore.put(id, new PasswordResetEntity(
                        v.resetId(), v.userId(), v.email(), v.otpHash(), v.purpose(), "CONSUMED",
                        v.attemptCount(), v.maxAttempts(), v.resendCount(), v.maxResends(),
                        v.resetTokenHash(), v.createdAt(), v.expiresAt(), v.cooldownUntil(), now
                ));
                return true;
            });

            PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
            when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

            AuthRateLimitProperties rateLimitProps = new AuthRateLimitProperties(
                    20, ipRegisterLimit, 20, 20, 10, Duration.ofSeconds(60), 1000, emailOtpLimit, Duration.ofMinutes(15)
            );
            EmailOtpRateLimiter emailLimiter = new EmailOtpRateLimiter(rateLimitProps);

            MockEnvironment env = new MockEnvironment();
            env.setProperty("moneylens.auth.registration.mode", "otp_required");

            RegistrationOtpService regOtpService = new RegistrationOtpService(
                    pendingRepo, userRepo, emailSender, templates,
                    new OtpProperties(OTP_HMAC_SECRET, Duration.ofMinutes(5), 5, Duration.ofSeconds(60), 3, true),
                    env, txManager, emailLimiter
            );

            @SuppressWarnings("unchecked")
            ObjectProvider<com.moneylens.backend.auth.session.SessionRevocationService> revProvider = mock(ObjectProvider.class);
            @SuppressWarnings("unchecked")
            ObjectProvider<com.moneylens.backend.auth.session.SessionMode> modeProvider = mock(ObjectProvider.class);

            PasswordResetService pwdResetService = new PasswordResetService(
                    resetRepo, userRepo, emailSender, templates,
                    new PasswordResetProperties(RESET_HMAC_SECRET, Duration.ofMinutes(5), 5, Duration.ofSeconds(60), 3),
                    env, txManager, revProvider, modeProvider, emailLimiter
            );

            byte[] jwtKey = Base64.getDecoder().decode("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
            JwtEncoder jwtEncoder = NimbusJwtEncoder.withSecretKey(new SecretKeySpec(jwtKey, "HmacSHA256")).build();
            JwtService jwtService = new JwtService(jwtEncoder, "moneylens-backend", 30);
            AuthService authService = new AuthService(userRepo, jwtService, 30);

            AuthController controller = new AuthController(authService, regOtpService, pwdResetService, env);
            this.mvc = MockMvcBuilders.standaloneSetup(controller)
                    .setControllerAdvice(new AuthRequestBodyAdvice(), new AuthExceptionHandler())
                    .addInterceptors(new AuthRateLimitInterceptor(rateLimitProps))
                    .build();
        }
    }

    private JsonNode postJson(MockMvc mvc, String path, Map<String, Object> body, String ip, int expectedStatus)
            throws Exception {
        MvcResult result = mvc.perform(post(path)
                        .contentType("application/json")
                        .content(json.writeValueAsString(body))
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        }))
                .andExpect(status().is(expectedStatus))
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static String extractOtpFromSmtp(byte[] rawBytes, String expectedRecipient) throws Exception {
        Session session = Session.getInstance(new Properties());
        MimeMessage mime = new MimeMessage(session, new ByteArrayInputStream(rawBytes));
        assertEquals(expectedRecipient, ((InternetAddress) mime.getAllRecipients()[0]).getAddress());
        String content = mime.getContent().toString();
        Matcher matcher = OTP_EXTRACT_PATTERN.matcher(content);
        assertTrue(matcher.matches(), "Expected 6-digit OTP in email body");
        return matcher.group(1);
    }

    private void assertLogsClean(String... forbiddenValues) {
        List<ILoggingEvent> all = new ArrayList<>();
        all.addAll(smtpLogAppender.list);
        all.addAll(resendLogAppender.list);
        for (ILoggingEvent event : all) {
            String msg = event.getFormattedMessage();
            assertFalse(msg.contains(SMTP_PASS), "Logs must never contain SMTP password");
            assertFalse(msg.contains(RESEND_KEY), "Logs must never contain Resend API key");
            for (String value : forbiddenValues) {
                if (value != null && !value.isEmpty()) {
                    assertFalse(msg.contains(value), "Logs must never contain OTP or PII: " + value);
                }
            }
        }
    }

    private static ObjectProvider<DataSource> emptyProvider() {
        return new ObjectProvider<>() {
            @Override public DataSource getObject(Object... args) { return null; }
            @Override public DataSource getIfAvailable() { return null; }
            @Override public DataSource getIfUnique() { return null; }
            @Override public DataSource getObject() { return null; }
        };
    }

    private TlsMaterial createLoopbackTlsMaterial() throws Exception {
        Path p12Path = tempDir.resolve("e2e-smtp-loopback.p12");
        char[] storePass = "test-keystore-pass".toCharArray();
        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();

        Process process = new ProcessBuilder(
                keytool, "-genkeypair", "-alias", "fakesmtp", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "1", "-storetype", "PKCS12", "-keystore", p12Path.toString(),
                "-storepass", new String(storePass), "-keypass", new String(storePass),
                "-dname", "CN=127.0.0.1,OU=QA,O=MoneyLens,C=VN",
                "-ext", "SAN=IP:127.0.0.1,DNS:localhost"
        ).redirectErrorStream(true).start();

        String toolOut = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), "keytool failed: " + toolOut);

        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream is = java.nio.file.Files.newInputStream(p12Path)) {
            ks.load(is, storePass);
        }

        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, storePass);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ks);

        SSLContext serverCtx = SSLContext.getInstance("TLS");
        serverCtx.init(kmf.getKeyManagers(), null, null);
        SSLContext clientCtx = SSLContext.getInstance("TLS");
        clientCtx.init(null, tmf.getTrustManagers(), null);
        return new TlsMaterial(serverCtx, clientCtx.getSocketFactory());
    }

    private record TlsMaterial(SSLContext serverContext, SSLSocketFactory clientTrustFactory) {}
    private enum FakeSmtpMode { STARTTLS_AUTH }
    private record CapturedSmtpMessage(String mailFrom, List<String> rcptTo, byte[] rawBytes) {}

    private static final class FakeSmtpServer implements Closeable {
        private final FakeSmtpMode mode;
        private final SSLContext sslContext;
        private final ServerSocket serverSocket;
        private final ExecutorService executor = Executors.newCachedThreadPool();
        private final List<CapturedSmtpMessage> captured = Collections.synchronizedList(new ArrayList<>());
        private volatile boolean running = true;
        private volatile boolean tlsUpgraded = false;
        private volatile String lastAuthUser;
        private volatile String lastAuthPass;

        FakeSmtpServer(FakeSmtpMode mode, SSLContext sslContext) throws IOException {
            this.mode = mode;
            this.sslContext = sslContext;
            this.serverSocket = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        }

        void start() {
            executor.submit(() -> {
                while (running) {
                    try {
                        Socket client = serverSocket.accept();
                        executor.submit(() -> handleClient(client));
                    } catch (IOException ignored) {
                        if (!running) break;
                    }
                }
            });
        }

        int port() { return serverSocket.getLocalPort(); }
        List<CapturedSmtpMessage> capturedMessages() { return List.copyOf(captured); }
        boolean wasTlsUpgraded() { return tlsUpgraded; }
        String lastAuthenticatedUser() { return lastAuthUser; }
        String lastAuthenticatedPassword() { return lastAuthPass; }

        private void handleClient(Socket rawSocket) {
            Socket socket = rawSocket;
            try {
                BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
                OutputStream out = socket.getOutputStream();
                writeLine(out, "220 127.0.0.1 MoneyLens FakeSMTP Ready");

                boolean tlsActive = false;
                boolean authenticated = false;
                String mailFrom = null;
                List<String> rcptList = new ArrayList<>();

                String line;
                while ((line = readLine(in)) != null) {
                    String upper = line.toUpperCase(Locale.ROOT);
                    if (upper.startsWith("EHLO ") || upper.startsWith("HELO ")) {
                        writeLine(out, "250-127.0.0.1 Hello");
                        if (!tlsActive && sslContext != null) {
                            writeLine(out, "250-STARTTLS");
                        }
                        if (tlsActive) {
                            writeLine(out, "250-AUTH PLAIN LOGIN");
                        }
                        writeLine(out, "250 SIZE 10485760");
                    } else if (upper.equals("STARTTLS")) {
                        writeLine(out, "220 2.0.0 Ready to start TLS");
                        SSLSocket sslSocket = (SSLSocket) sslContext.getSocketFactory()
                                .createSocket(socket, "127.0.0.1", socket.getPort(), true);
                        sslSocket.setUseClientMode(false);
                        sslSocket.startHandshake();
                        socket = sslSocket;
                        in = new BufferedInputStream(socket.getInputStream());
                        out = socket.getOutputStream();
                        tlsActive = true;
                        tlsUpgraded = true;
                    } else if (upper.startsWith("AUTH PLAIN")) {
                        String b64 = line.length() > 10 ? line.substring(10).trim() : "";
                        if (b64.isEmpty()) {
                            writeLine(out, "334 ");
                            b64 = readLine(in);
                        }
                        byte[] decoded = Base64.getDecoder().decode(b64.trim());
                        String[] parts = new String(decoded, StandardCharsets.UTF_8).split("\u0000", -1);
                        lastAuthUser = parts.length >= 2 ? parts[1] : "";
                        lastAuthPass = parts.length >= 3 ? parts[2] : "";
                        authenticated = true;
                        writeLine(out, "235 2.7.0 Authentication successful");
                    } else if (upper.equals("AUTH LOGIN")) {
                        writeLine(out, "334 VXNlcm5hbWU6");
                        lastAuthUser = new String(Base64.getDecoder().decode(readLine(in).trim()), StandardCharsets.UTF_8);
                        writeLine(out, "334 UGFzc3dvcmQ6");
                        lastAuthPass = new String(Base64.getDecoder().decode(readLine(in).trim()), StandardCharsets.UTF_8);
                        authenticated = true;
                        writeLine(out, "235 2.7.0 Authentication successful");
                    } else if (upper.startsWith("MAIL FROM:")) {
                        if (!authenticated) {
                            writeLine(out, "530 5.7.0 Authentication required");
                        } else {
                            mailFrom = line.substring(10).trim();
                            writeLine(out, "250 2.1.0 OK");
                        }
                    } else if (upper.startsWith("RCPT TO:")) {
                        rcptList.add(line.substring(8).trim());
                        writeLine(out, "250 2.1.5 OK");
                    } else if (upper.equals("DATA")) {
                        writeLine(out, "354 End data with <CR><LF>.<CR><LF>");
                        ByteArrayOutputStream rawMsg = new ByteArrayOutputStream();
                        String dataLine;
                        while ((dataLine = readLine(in)) != null) {
                            if (".".equals(dataLine)) break;
                            if (dataLine.startsWith("..")) dataLine = dataLine.substring(1);
                            rawMsg.write(dataLine.getBytes(StandardCharsets.ISO_8859_1));
                            rawMsg.write('\r');
                            rawMsg.write('\n');
                        }
                        captured.add(new CapturedSmtpMessage(mailFrom, List.copyOf(rcptList), rawMsg.toByteArray()));
                        mailFrom = null;
                        rcptList.clear();
                        writeLine(out, "250 2.0.0 OK queued");
                    } else if (upper.equals("QUIT")) {
                        writeLine(out, "221 2.0.0 Bye");
                        break;
                    } else if (upper.equals("RSET")) {
                        mailFrom = null;
                        rcptList.clear();
                        writeLine(out, "250 2.0.0 OK");
                    } else {
                        writeLine(out, "502 5.5.1 Command not implemented");
                    }
                }
            } catch (Exception ignored) {
            } finally {
                try { socket.close(); } catch (IOException ignored) {}
            }
        }

        private static void writeLine(OutputStream out, String line) throws IOException {
            out.write((line + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }

        private static String readLine(InputStream in) throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            int prev = -1;
            int b;
            while ((b = in.read()) != -1) {
                if (b == '\n') {
                    byte[] bytes = buf.toByteArray();
                    int len = bytes.length;
                    if (prev == '\r' && len > 0) len--;
                    return new String(bytes, 0, len, StandardCharsets.ISO_8859_1);
                }
                buf.write(b);
                prev = b;
            }
            return buf.size() == 0 ? null : buf.toString(StandardCharsets.ISO_8859_1);
        }

        @Override
        public void close() throws IOException {
            running = false;
            serverSocket.close();
            executor.shutdownNow();
        }
    }
}
