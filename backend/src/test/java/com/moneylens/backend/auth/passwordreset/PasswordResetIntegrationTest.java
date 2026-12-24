package com.moneylens.backend.auth.passwordreset;

import com.moneylens.backend.email.EmailSender;
import com.moneylens.backend.email.EmailType;
import com.moneylens.backend.email.qa.InMemoryEmailSender;
import com.moneylens.backend.qa.QaMariaDbSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "moneylens.mariadb.qa", matches = "true")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PasswordResetIntegrationTest.QaConfiguration.class)
@TestPropertySource(properties = {
        "moneylens.email.provider=qa-in-memory",
        "moneylens.email.qa-enabled=true",
        "moneylens.auth.password-reset.secret=test-password-reset-secret-at-least-32-bytes-long",
        "moneylens.auth.password-reset.ttl=5m",
        "moneylens.auth.password-reset.max-attempts=5",
        "moneylens.auth.password-reset.cooldown=60s",
        "moneylens.auth.password-reset.max-resends=3",
        "moneylens.auth.rate-limit.register-limit=20"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class PasswordResetIntegrationTest {

    static final String SCHEMA = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final MariaDBContainer DATABASE = new MariaDBContainer(QaMariaDbSupport.IMAGE)
            .withCommand("--sql-mode=" + QaMariaDbSupport.SQL_MODE)
            .withDatabaseName(SCHEMA)
            .withUsername("qa_pwd_reset")
            .withPassword(UUID.randomUUID().toString())
            .withReuse(false);

    @TestConfiguration(proxyBeanMethods = false)
    static class QaConfiguration {
        @Bean
        DataSource dataSource() {
            return new AbstractDataSource() {
                @Override
                public Connection getConnection() throws SQLException {
                    return QaMariaDbSupport.connect(DATABASE, SCHEMA);
                }

                @Override
                public Connection getConnection(String user, String password) throws SQLException {
                    throw new SQLException("QA credential overrides forbidden");
                }
            };
        }
    }

    @LocalServerPort
    int port;

    @Autowired
    DataSource source;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper json;

    @Autowired
    EmailSender emailSender;

    private final org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder passwordEncoder =
            new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12);

    static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    static final String LOCAL_USER_EMAIL = "local-user@example.com";
    static final String GOOGLE_USER_EMAIL = "google-user@example.com";
    static final String OLD_PASSWORD = "OldPassword123!";
    static final String NEW_PASSWORD = "NewPassword456!";

    @BeforeAll
    static void schema(@Autowired DataSource source) throws Exception {
        try (var connection = source.getConnection()) {
            assertEquals(SCHEMA, connection.getCatalog());
            assertNotEquals(3306, DATABASE.getMappedPort(3306));
        }
        new ResourceDatabasePopulator(new ClassPathResource("qa/auth-users-contract.sql")).execute(source);
        new ResourceDatabasePopulator(new ClassPathResource("qa/password-reset-contract.sql")).execute(source);
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM password_resets");
        jdbc.update("DELETE FROM users");
        if (emailSender instanceof InMemoryEmailSender inMemory) {
            inMemory.clear();
        }
    }

    @AfterAll
    static void closeClient() {
        HTTP.close();
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return HTTP.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> requestPasswordReset(String email) throws Exception {
        Map<String, String> map = new HashMap<>();
        map.put("email", email);
        return post("/api/auth/password-reset/request", json.writeValueAsString(map));
    }

    private HttpResponse<String> verifyOtp(String resetId, String otp) throws Exception {
        Map<String, String> map = new HashMap<>();
        map.put("resetId", resetId);
        map.put("otp", otp);
        return post("/api/auth/password-reset/verify", json.writeValueAsString(map));
    }

    private HttpResponse<String> resendOtp(String resetId) throws Exception {
        Map<String, String> map = new HashMap<>();
        map.put("resetId", resetId);
        return post("/api/auth/password-reset/resend", json.writeValueAsString(map));
    }

    private HttpResponse<String> confirmReset(String resetId, String resetToken, String newPassword) throws Exception {
        Map<String, String> map = new HashMap<>();
        map.put("resetId", resetId);
        map.put("resetToken", resetToken);
        map.put("newPassword", newPassword);
        return post("/api/auth/password-reset/confirm", json.writeValueAsString(map));
    }

    private HttpResponse<String> login(String email, String password) throws Exception {
        Map<String, String> map = new HashMap<>();
        map.put("email", email);
        map.put("password", password);
        return post("/api/auth/login", json.writeValueAsString(map));
    }

    private String extractOtpFromEmail(String recipientEmail) {
        assertTrue(emailSender instanceof InMemoryEmailSender);
        InMemoryEmailSender inbox = (InMemoryEmailSender) emailSender;
        var emailOpt = inbox.findLatestFor(recipientEmail, EmailType.PASSWORD_RESET_OTP);
        assertTrue(emailOpt.isPresent(), "Expected PASSWORD_RESET_OTP email in inbox");

        Matcher matcher = Pattern.compile("([0-9]{6})").matcher(emailOpt.get().textBody());
        assertTrue(matcher.find(), "Could not find 6-digit OTP in email body");
        return matcher.group(1);
    }

    private long createLocalUser(String email, String password) {
        String hash = passwordEncoder.encode(password);
        jdbc.update(
                "INSERT INTO users (full_name, email, password_hash, auth_provider, account_status, created_at, updated_at) " +
                        "VALUES (?, ?, ?, 'LOCAL', 'ACTIVE', NOW(), NOW())",
                "Local User", email, hash
        );
        return jdbc.queryForObject("SELECT user_id FROM users WHERE email = ?", Long.class, email);
    }

    private long createGoogleUser(String email) {
        jdbc.update(
                "INSERT INTO users (full_name, email, password_hash, auth_provider, account_status, created_at, updated_at) " +
                        "VALUES (?, ?, NULL, 'GOOGLE', 'ACTIVE', NOW(), NOW())",
                "Google User", email
        );
        return jdbc.queryForObject("SELECT user_id FROM users WHERE email = ?", Long.class, email);
    }

    @Test
    void endToEnd_PasswordReset_Request_Verify_Confirm_ThenLoginWithNewPassword() throws Exception {
        createLocalUser(LOCAL_USER_EMAIL, OLD_PASSWORD);

        // Pre-condition: login works with old password
        var initialLogin = login(LOCAL_USER_EMAIL, OLD_PASSWORD);
        assertEquals(200, initialLogin.statusCode());

        // 1. Request Password Reset
        var reqResponse = requestPasswordReset(LOCAL_USER_EMAIL);
        assertEquals(200, reqResponse.statusCode());
        JsonNode reqBody = json.readTree(reqResponse.body());
        String resetId = reqBody.get("resetId").asText();
        assertNotNull(resetId);
        assertEquals(300, reqBody.get("expiresInSeconds").asLong());
        assertEquals(60, reqBody.get("cooldownSeconds").asLong());

        // 2. Verify DB state: password_resets record exists and is PENDING
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM password_resets WHERE reset_id = ?", Integer.class, resetId));
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM password_resets WHERE reset_id = ?", String.class, resetId));

        // 3. Extract OTP from in-memory email
        String otp = extractOtpFromEmail(LOCAL_USER_EMAIL);
        assertEquals(6, otp.length());

        // 4. Verify OTP
        var verifyResponse = verifyOtp(resetId, otp);
        assertEquals(200, verifyResponse.statusCode());
        JsonNode verifyBody = json.readTree(verifyResponse.body());
        String resetToken = verifyBody.get("resetToken").asText();
        assertNotNull(resetToken);
        assertFalse(resetToken.isBlank());

        // 5. DB state after verification: status is VERIFIED, reset_token_hash is populated
        assertEquals("VERIFIED", jdbc.queryForObject("SELECT status FROM password_resets WHERE reset_id = ?", String.class, resetId));
        assertNotNull(jdbc.queryForObject("SELECT reset_token_hash FROM password_resets WHERE reset_id = ?", byte[].class, resetId));

        // 6. Confirm Reset with new password
        var confirmResponse = confirmReset(resetId, resetToken, NEW_PASSWORD);
        if (confirmResponse.statusCode() != 200) {
            System.err.println("CONFIRM FAILED: status=" + confirmResponse.statusCode() + " body=" + confirmResponse.body());
        }
        assertEquals(200, confirmResponse.statusCode(), () -> "Confirm failed with body: " + confirmResponse.body());
        JsonNode confirmBody = json.readTree(confirmResponse.body());
        assertTrue(confirmBody.get("message").asText().contains("thành công"));

        // 7. DB state after confirm: status is CONSUMED
        assertEquals("CONSUMED", jdbc.queryForObject("SELECT status FROM password_resets WHERE reset_id = ?", String.class, resetId));

        // 8. Verify security alert email was sent
        InMemoryEmailSender inbox = (InMemoryEmailSender) emailSender;
        assertTrue(inbox.findLatestFor(LOCAL_USER_EMAIL, EmailType.SECURITY_ALERT).isPresent(),
                "Expected SECURITY_ALERT alert email");

        // 9. Login with OLD password must FAIL (401)
        var oldLogin = login(LOCAL_USER_EMAIL, OLD_PASSWORD);
        assertEquals(401, oldLogin.statusCode());

        // 10. Login with NEW password must SUCCEED (200)
        var newLogin = login(LOCAL_USER_EMAIL, NEW_PASSWORD);
        assertEquals(200, newLogin.statusCode());
        JsonNode loginBody = json.readTree(newLogin.body());
        assertTrue(loginBody.has("accessToken"));
    }

    @Test
    void requestPasswordReset_WhenUserDoesNotExist_ReturnsGeneric200_NoEmailSent() throws Exception {
        var response = requestPasswordReset("nonexistent@example.com");
        assertEquals(200, response.statusCode());
        JsonNode body = json.readTree(response.body());
        assertNotNull(body.get("resetId").asText());
        assertTrue(body.get("message").asText().contains("Nếu email tồn tại trong hệ thống"));

        // Anti-enumeration: No email sent, no row inserted in DB
        InMemoryEmailSender inbox = (InMemoryEmailSender) emailSender;
        assertTrue(inbox.findLatestFor("nonexistent@example.com", EmailType.PASSWORD_RESET_OTP).isEmpty());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM password_resets", Integer.class));
    }

    @Test
    void requestPasswordReset_WhenGoogleUser_ReturnsGeneric200_NoEmailSent() throws Exception {
        createGoogleUser(GOOGLE_USER_EMAIL);

        var response = requestPasswordReset(GOOGLE_USER_EMAIL);
        assertEquals(200, response.statusCode());
        JsonNode body = json.readTree(response.body());
        assertNotNull(body.get("resetId").asText());
        assertTrue(body.get("message").asText().contains("Nếu email tồn tại trong hệ thống"));

        // Anti-enumeration & protection for Google users: No email sent, no row in password_resets
        InMemoryEmailSender inbox = (InMemoryEmailSender) emailSender;
        assertTrue(inbox.findLatestFor(GOOGLE_USER_EMAIL, EmailType.PASSWORD_RESET_OTP).isEmpty());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM password_resets", Integer.class));
    }

    @Test
    void verifyOtp_WithInvalidCode_IncrementsAttempts_LocksAfterMaxAttempts() throws Exception {
        createLocalUser(LOCAL_USER_EMAIL, OLD_PASSWORD);

        var reqResponse = requestPasswordReset(LOCAL_USER_EMAIL);
        String resetId = json.readTree(reqResponse.body()).get("resetId").asText();

        // 4 failed attempts: returns 400
        for (int i = 1; i <= 4; i++) {
            var failRes = verifyOtp(resetId, "000000");
            assertEquals(400, failRes.statusCode());
            assertEquals(i, jdbc.queryForObject("SELECT attempt_count FROM password_resets WHERE reset_id = ?", Integer.class, resetId));
            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM password_resets WHERE reset_id = ?", String.class, resetId));
        }

        // 5th failed attempt: reaches max_attempts -> locks request
        var fifthFail = verifyOtp(resetId, "000000");
        assertEquals(400, fifthFail.statusCode());
        assertEquals(5, jdbc.queryForObject("SELECT attempt_count FROM password_resets WHERE reset_id = ?", Integer.class, resetId));
        assertEquals("LOCKED", jdbc.queryForObject("SELECT status FROM password_resets WHERE reset_id = ?", String.class, resetId));

        // Subsequent attempt after lock returns 400 locked error
        var lockedRes = verifyOtp(resetId, "123456");
        assertEquals(400, lockedRes.statusCode());
    }

    @Test
    void confirmReset_WithInvalidOrReplayedToken_Fails() throws Exception {
        createLocalUser(LOCAL_USER_EMAIL, OLD_PASSWORD);

        var reqResponse = requestPasswordReset(LOCAL_USER_EMAIL);
        String resetId = json.readTree(reqResponse.body()).get("resetId").asText();
        String otp = extractOtpFromEmail(LOCAL_USER_EMAIL);

        var verifyResponse = verifyOtp(resetId, otp);
        String resetToken = json.readTree(verifyResponse.body()).get("resetToken").asText();

        // Attempt confirm with WRONG token
        var wrongTokenRes = confirmReset(resetId, "wrong-token-abc", NEW_PASSWORD);
        assertEquals(400, wrongTokenRes.statusCode());

        // Correct confirm succeeds
        var confirmRes = confirmReset(resetId, resetToken, NEW_PASSWORD);
        assertEquals(200, confirmRes.statusCode());

        // Replay attempt fails because status is CONSUMED
        var replayRes = confirmReset(resetId, resetToken, "AnotherPassword789!");
        assertEquals(400, replayRes.statusCode());
    }

    @Test
    void resendOtp_WithinCooldown_FailsWithTooManyRequests() throws Exception {
        createLocalUser(LOCAL_USER_EMAIL, OLD_PASSWORD);

        var reqResponse = requestPasswordReset(LOCAL_USER_EMAIL);
        String resetId = json.readTree(reqResponse.body()).get("resetId").asText();

        // Immediate resend within 60s cooldown must return 429
        var resendRes = resendOtp(resetId);
        assertEquals(429, resendRes.statusCode());
    }

    @Test
    void confirmReset_DbFailureDuringTransaction_RollsBackConsume() throws Exception {
        long userId = createLocalUser(LOCAL_USER_EMAIL, OLD_PASSWORD);

        var reqResponse = requestPasswordReset(LOCAL_USER_EMAIL);
        String resetId = json.readTree(reqResponse.body()).get("resetId").asText();
        String otp = extractOtpFromEmail(LOCAL_USER_EMAIL);

        var verifyResponse = verifyOtp(resetId, otp);
        String resetToken = json.readTree(verifyResponse.body()).get("resetToken").asText();

        // Simulate user deleted or missing before password hash update
        // We temporarily disable foreign keys to delete the user without cascading delete to password_resets
        jdbc.execute("SET FOREIGN_KEY_CHECKS=0");
        jdbc.update("DELETE FROM users WHERE user_id = ?", userId);
        jdbc.execute("SET FOREIGN_KEY_CHECKS=1");

        // Attempt confirm reset -> updatePasswordHash fails because user no longer exists
        var confirmRes = confirmReset(resetId, resetToken, NEW_PASSWORD);
        assertEquals(500, confirmRes.statusCode());

        // Verify transaction rolled back: password_resets is STILL VERIFIED (not CONSUMED) and consumed_at IS NULL
        assertEquals("VERIFIED", jdbc.queryForObject("SELECT status FROM password_resets WHERE reset_id = ?", String.class, resetId));
        assertNull(jdbc.queryForObject("SELECT consumed_at FROM password_resets WHERE reset_id = ?", String.class, resetId));

        // Security alert must NOT have been sent
        InMemoryEmailSender inbox = (InMemoryEmailSender) emailSender;
        assertTrue(inbox.findLatestFor(LOCAL_USER_EMAIL, EmailType.SECURITY_ALERT).isEmpty(),
                "SECURITY_ALERT email must not be sent on failed transaction");
    }

    @Test
    void confirmReset_ConcurrentRequests_OnlyOneSucceeds() throws Exception {
        createLocalUser(LOCAL_USER_EMAIL, OLD_PASSWORD);

        var reqResponse = requestPasswordReset(LOCAL_USER_EMAIL);
        String resetId = json.readTree(reqResponse.body()).get("resetId").asText();
        String otp = extractOtpFromEmail(LOCAL_USER_EMAIL);

        var verifyResponse = verifyOtp(resetId, otp);
        String resetToken = json.readTree(verifyResponse.body()).get("resetToken").asText();

        java.util.concurrent.CountDownLatch startLatch = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger successCount = new java.util.concurrent.atomic.AtomicInteger(0);
        java.util.concurrent.atomic.AtomicInteger failureCount = new java.util.concurrent.atomic.AtomicInteger(0);

        java.util.concurrent.Callable<Void> task = () -> {
            startLatch.await();
            var res = confirmReset(resetId, resetToken, NEW_PASSWORD);
            if (res.statusCode() == 200) {
                successCount.incrementAndGet();
            } else if (res.statusCode() == 400) {
                failureCount.incrementAndGet();
            }
            return null;
        };

        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        var f1 = executor.submit(task);
        var f2 = executor.submit(task);

        startLatch.countDown();
        f1.get();
        f2.get();
        executor.shutdown();

        assertEquals(1, successCount.get(), "Exactly one concurrent confirm request must succeed");
        assertEquals(1, failureCount.get(), "Concurrent confirm request must fail with 400");
        assertEquals("CONSUMED", jdbc.queryForObject("SELECT status FROM password_resets WHERE reset_id = ?", String.class, resetId));
    }

    @Test
    void resendOtp_ConcurrentRequests_OnlyOneSucceeds() throws Exception {
        createLocalUser(LOCAL_USER_EMAIL, OLD_PASSWORD);

        var reqResponse = requestPasswordReset(LOCAL_USER_EMAIL);
        String resetId = json.readTree(reqResponse.body()).get("resetId").asText();

        // Expire cooldown directly in DB
        jdbc.update("UPDATE password_resets SET cooldown_until = DATE_SUB(NOW(), INTERVAL 1 SECOND) WHERE reset_id = ?", resetId);

        java.util.concurrent.CountDownLatch startLatch = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger successCount = new java.util.concurrent.atomic.AtomicInteger(0);
        java.util.concurrent.atomic.AtomicInteger failCount = new java.util.concurrent.atomic.AtomicInteger(0);

        java.util.concurrent.Callable<Void> task = () -> {
            startLatch.await();
            var res = resendOtp(resetId);
            if (res.statusCode() == 200) {
                successCount.incrementAndGet();
            } else {
                failCount.incrementAndGet();
            }
            return null;
        };

        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        var f1 = executor.submit(task);
        var f2 = executor.submit(task);

        startLatch.countDown();
        f1.get();
        f2.get();
        executor.shutdown();

        assertEquals(1, successCount.get(), "Exactly one concurrent resend request must succeed");
        assertEquals(1, failCount.get(), "Second concurrent resend request must fail");
        assertEquals(1, jdbc.queryForObject("SELECT resend_count FROM password_resets WHERE reset_id = ?", Integer.class, resetId));
    }
}
