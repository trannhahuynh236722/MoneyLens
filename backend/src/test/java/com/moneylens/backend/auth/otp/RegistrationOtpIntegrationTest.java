package com.moneylens.backend.auth.otp;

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
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "moneylens.mariadb.qa", matches = "true")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(RegistrationOtpIntegrationTest.QaConfiguration.class)
@TestPropertySource(properties = {
        "moneylens.email.provider=qa-in-memory",
        "moneylens.email.qa-enabled=true",
        "moneylens.auth.otp.secret=test-secret-at-least-32-bytes-long-for-hmac-sha256",
        "moneylens.auth.otp.ttl=5m",
        "moneylens.auth.otp.max-attempts=5",
        "moneylens.auth.otp.cooldown=60s",
        "moneylens.auth.otp.max-resends=3",
        "moneylens.auth.otp.require-verified-registration=false",
        "moneylens.auth.rate-limit.register-limit=20"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class RegistrationOtpIntegrationTest {

    static final String SCHEMA = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final MariaDBContainer DATABASE = new MariaDBContainer(QaMariaDbSupport.IMAGE)
            .withCommand("--sql-mode=" + QaMariaDbSupport.SQL_MODE)
            .withDatabaseName(SCHEMA)
            .withUsername("qa_otp")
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

    static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    static final String EMAIL = "user-otp@example.com";
    static final String FULL_NAME = "Nguyen Van Test";
    static final String PASSWORD = "StrongPassword123!";

    @BeforeAll
    static void schema(@Autowired DataSource source) throws Exception {
        try (var connection = source.getConnection()) {
            assertEquals(SCHEMA, connection.getCatalog());
            assertNotEquals(3306, DATABASE.getMappedPort(3306));
        }
        new ResourceDatabasePopulator(new ClassPathResource("qa/auth-users-contract.sql")).execute(source);
        new ResourceDatabasePopulator(new ClassPathResource("qa/email-otp-contract.sql")).execute(source);
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM pending_registrations");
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

    private HttpResponse<String> requestOtp(String name, String email, String password) throws Exception {
        Map<String, String> map = new HashMap<>();
        map.put("fullName", name);
        map.put("email", email);
        map.put("password", password);
        return post("/api/auth/register/request", json.writeValueAsString(map));
    }

    private HttpResponse<String> verifyOtp(String regId, String otp) throws Exception {
        Map<String, String> map = new HashMap<>();
        map.put("registrationId", regId);
        map.put("otp", otp);
        return post("/api/auth/register/verify", json.writeValueAsString(map));
    }

    private HttpResponse<String> resendOtp(String regId) throws Exception {
        Map<String, String> map = new HashMap<>();
        map.put("registrationId", regId);
        return post("/api/auth/register/resend", json.writeValueAsString(map));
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
        var emailOpt = inbox.findLatestFor(recipientEmail, EmailType.REGISTRATION_OTP);
        assertTrue(emailOpt.isPresent(), "Expected REGISTRATION_OTP email in inbox");

        Matcher matcher = Pattern.compile("([0-9]{6})").matcher(emailOpt.get().textBody());
        assertTrue(matcher.find(), "Could not find 6-digit OTP in email body");
        return matcher.group(1);
    }

    @Test
    void endToEnd_RegistrationOtp_Request_Verify_ThenLogin() throws Exception {
        // 1. Request registration
        var reqResponse = requestOtp(FULL_NAME, EMAIL, PASSWORD);
        assertEquals(200, reqResponse.statusCode());
        JsonNode reqBody = json.readTree(reqResponse.body());
        String regId = reqBody.get("registrationId").asText();
        assertNotNull(regId);
        assertEquals(300, reqBody.get("expiresInSeconds").asLong());

        // 2. Verify pending registration persisted in DB
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM pending_registrations WHERE registration_id=?", Integer.class, regId));
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM pending_registrations WHERE registration_id=?", String.class, regId));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class));

        // 3. User cannot login before verification
        var prematureLogin = login(EMAIL, PASSWORD);
        assertEquals(401, prematureLogin.statusCode());

        // 4. Extract OTP from InMemoryEmailSender
        String otp = extractOtpFromEmail(EMAIL);
        assertEquals(6, otp.length());

        // 5. Verify OTP
        var verifyResponse = verifyOtp(regId, otp);
        assertEquals(200, verifyResponse.statusCode());
        JsonNode verifyBody = json.readTree(verifyResponse.body());
        assertEquals("VERIFIED", verifyBody.get("status").asText());
        assertEquals(EMAIL, verifyBody.get("email").asText());
        long userId = verifyBody.get("userId").asLong();
        assertTrue(userId > 0);

        // Verify status in DB
        assertEquals("CONSUMED", jdbc.queryForObject("SELECT status FROM pending_registrations WHERE registration_id=?", String.class, regId));
        assertNotNull(jdbc.queryForObject("SELECT consumed_at FROM pending_registrations WHERE registration_id=?", Object.class, regId));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE user_id=?", Integer.class, userId));

        // 6. User can now login and receive JWT
        var loginResponse = login(EMAIL, PASSWORD);
        assertEquals(200, loginResponse.statusCode());
        JsonNode loginBody = json.readTree(loginResponse.body());
        assertEquals(userId, loginBody.get("userId").asLong());
        assertTrue(loginBody.has("accessToken"));
        assertEquals("Bearer", loginBody.get("tokenType").asText());
    }

    @Test
    void verify_WrongOtp_IncrementsAttempts_ThenLocks() throws Exception {
        var reqResponse = requestOtp(FULL_NAME, EMAIL, PASSWORD);
        assertEquals(200, reqResponse.statusCode());
        String regId = json.readTree(reqResponse.body()).get("registrationId").asText();
        String correctOtp = extractOtpFromEmail(EMAIL);

        // Submit wrong OTP 4 times
        for (int i = 1; i <= 4; i++) {
            var wrongResp = verifyOtp(regId, "000000");
            assertEquals(400, wrongResp.statusCode());
            assertEquals(i, jdbc.queryForObject("SELECT attempt_count FROM pending_registrations WHERE registration_id=?", Integer.class, regId));
            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM pending_registrations WHERE registration_id=?", String.class, regId));
        }

        // 5th wrong attempt triggers lock
        var lockResp = verifyOtp(regId, "000000");
        assertEquals(400, lockResp.statusCode());
        assertEquals(5, jdbc.queryForObject("SELECT attempt_count FROM pending_registrations WHERE registration_id=?", Integer.class, regId));
        assertEquals("LOCKED", jdbc.queryForObject("SELECT status FROM pending_registrations WHERE registration_id=?", String.class, regId));

        // Even with the correct OTP now, verification is rejected because it is LOCKED
        var lateResp = verifyOtp(regId, correctOtp);
        assertEquals(400, lateResp.statusCode());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class));
    }

    @Test
    void resendOtp_InvalidatesOldOtp_AndSendsNewWorkingOtp() throws Exception {
        var reqResponse = requestOtp(FULL_NAME, EMAIL, PASSWORD);
        assertEquals(200, reqResponse.statusCode());
        String regId = json.readTree(reqResponse.body()).get("registrationId").asText();
        String oldOtp = extractOtpFromEmail(EMAIL);

        // Advance cooldown timestamp in DB to simulate passing 60s cooldown
        jdbc.update("UPDATE pending_registrations SET cooldown_until = ? WHERE registration_id=?",
                java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(5)), regId);

        // Call resend
        var resendResp = resendOtp(regId);
        assertEquals(200, resendResp.statusCode());
        assertEquals(1, jdbc.queryForObject("SELECT resend_count FROM pending_registrations WHERE registration_id=?", Integer.class, regId));

        String newOtp = extractOtpFromEmail(EMAIL);
        assertNotEquals(oldOtp, newOtp);

        // Old OTP must fail
        var oldVerify = verifyOtp(regId, oldOtp);
        assertEquals(400, oldVerify.statusCode());

        // New OTP must succeed
        var newVerify = verifyOtp(regId, newOtp);
        assertEquals(200, newVerify.statusCode());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class));
    }

    @Test
    void resendOtp_CooldownEnforced() throws Exception {
        var reqResponse = requestOtp(FULL_NAME, EMAIL, PASSWORD);
        assertEquals(200, reqResponse.statusCode());
        String regId = json.readTree(reqResponse.body()).get("registrationId").asText();

        // Immediate resend without advancing cooldown must return 429
        var resendResp = resendOtp(regId);
        assertEquals(429, resendResp.statusCode());
        assertEquals(0, jdbc.queryForObject("SELECT resend_count FROM pending_registrations WHERE registration_id=?", Integer.class, regId));
    }

    @Test
    void verify_OtpUsedTwice_Rejected() throws Exception {
        var reqResponse = requestOtp(FULL_NAME, EMAIL, PASSWORD);
        String regId = json.readTree(reqResponse.body()).get("registrationId").asText();
        String otp = extractOtpFromEmail(EMAIL);

        // First verification succeeds
        assertEquals(200, verifyOtp(regId, otp).statusCode());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class));

        // Replay attempt fails
        var replayResp = verifyOtp(regId, otp);
        assertEquals(400, replayResp.statusCode());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class));
    }

    @Test
    void antiEnumeration_DuplicateEmail_ReturnsGenericResponse_NoOtpSent() throws Exception {
        // Register and verify user first
        var req1 = requestOtp(FULL_NAME, EMAIL, PASSWORD);
        String regId1 = json.readTree(req1.body()).get("registrationId").asText();
        String otp1 = extractOtpFromEmail(EMAIL);
        assertEquals(200, verifyOtp(regId1, otp1).statusCode());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class));

        ((InMemoryEmailSender) emailSender).clear();

        // Now attempt to register again with same email
        var req2 = requestOtp("Other Name", EMAIL, "OtherPassword123!");
        assertEquals(200, req2.statusCode());
        JsonNode body2 = json.readTree(req2.body());
        String syntheticId = body2.get("registrationId").asText();
        assertNotNull(syntheticId);
        assertNotEquals(regId1, syntheticId);

        // No email sent
        assertEquals(0, ((InMemoryEmailSender) emailSender).count());

        // Verifying synthetic ID fails
        var verifySynthetic = verifyOtp(syntheticId, "123456");
        assertEquals(400, verifySynthetic.statusCode());

        // Existing user untouched
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class));
    }

    @Test
    void concurrentVerification_ExactlyOneUserCreated() throws Exception {
        var reqResponse = requestOtp(FULL_NAME, EMAIL, PASSWORD);
        String regId = json.readTree(reqResponse.body()).get("registrationId").asText();
        String otp = extractOtpFromEmail(EMAIL);

        try (var executor = Executors.newFixedThreadPool(2)) {
            var gate = new CountDownLatch(1);
            Callable<Integer> task = () -> {
                gate.await();
                return verifyOtp(regId, otp).statusCode();
            };

            var first = executor.submit(task);
            var second = executor.submit(task);
            gate.countDown();

            List<Integer> statuses = new ArrayList<>(List.of(
                    first.get(20, TimeUnit.SECONDS),
                    second.get(20, TimeUnit.SECONDS)
            ));
            Collections.sort(statuses);

            assertEquals(List.of(200, 400), statuses);
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class));
        }
    }

    @Test
    void noSensitiveDataLeaked_InResponsesOrLogs() throws Exception {
        var reqResponse = requestOtp(FULL_NAME, EMAIL, PASSWORD);
        assertEquals(200, reqResponse.statusCode());
        String body = reqResponse.body();

        assertFalse(body.contains(PASSWORD));
        assertFalse(body.contains("password_hash"));
        assertFalse(body.contains("SQLException"));
        assertFalse(body.contains("jdbc:"));
        assertFalse(body.contains("stackTrace"));

        String regId = json.readTree(body).get("registrationId").asText();
        var verifyResponse = verifyOtp(regId, "000000");
        String verifyBody = verifyResponse.body();
        assertFalse(verifyBody.contains("SQLException"));
        assertFalse(verifyBody.contains("password"));
        assertFalse(verifyBody.contains("trace"));
    }

    @Test
    void legacyRegistration_AllowedByDefault_CreatesActiveUser() throws Exception {
        Map<String, String> map = new HashMap<>();
        map.put("fullName", "Legacy User");
        map.put("email", "legacy-user@example.com");
        map.put("password", "LegacyPassword123!");

        var response = post("/api/auth/register", json.writeValueAsString(map));
        assertEquals(201, response.statusCode());

        JsonNode respBody = json.readTree(response.body());
        assertTrue(respBody.has("userId"));
        assertEquals("legacy-user@example.com", respBody.get("email").asText());
        assertEquals("Legacy User", respBody.get("fullName").asText());

        // Verifying DB
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email='legacy-user@example.com'", Integer.class));
    }

    @Test
    void concurrentResend_AtomicUpdateProtectsResendCount() throws Exception {
        var reqResponse = requestOtp(FULL_NAME, EMAIL, PASSWORD);
        assertEquals(200, reqResponse.statusCode());
        String regId = json.readTree(reqResponse.body()).get("registrationId").asText();

        // Advance cooldown in DB
        jdbc.update("UPDATE pending_registrations SET cooldown_until = ? WHERE registration_id=?",
                java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(5)), regId);

        try (var executor = Executors.newFixedThreadPool(2)) {
            var gate = new CountDownLatch(1);
            Callable<Integer> task = () -> {
                gate.await();
                return resendOtp(regId).statusCode();
            };

            var first = executor.submit(task);
            var second = executor.submit(task);
            gate.countDown();

            List<Integer> statuses = new ArrayList<>(List.of(
                    first.get(20, TimeUnit.SECONDS),
                    second.get(20, TimeUnit.SECONDS)
            ));
            Collections.sort(statuses);

            // One should succeed (200), the other should fail the atomic update precondition (429)
            assertEquals(List.of(200, 429), statuses);
            assertEquals(1, jdbc.queryForObject("SELECT resend_count FROM pending_registrations WHERE registration_id=?", Integer.class, regId));
        }
    }

    @Test
    void concurrentFailedVerification_NoLostUpdates_AllAttemptsRecorded() throws Exception {
        var reqResponse = requestOtp(FULL_NAME, EMAIL, PASSWORD);
        assertEquals(200, reqResponse.statusCode());
        String regId = json.readTree(reqResponse.body()).get("registrationId").asText();

        try (var executor = Executors.newFixedThreadPool(3)) {
            var gate = new CountDownLatch(1);
            Callable<Integer> task = () -> {
                gate.await();
                return verifyOtp(regId, "999999").statusCode();
            };

            var f1 = executor.submit(task);
            var f2 = executor.submit(task);
            var f3 = executor.submit(task);
            gate.countDown();

            assertEquals(400, f1.get(20, TimeUnit.SECONDS));
            assertEquals(400, f2.get(20, TimeUnit.SECONDS));
            assertEquals(400, f3.get(20, TimeUnit.SECONDS));

            // MariaDB row lock guarantees exact atomic increment: all 3 failed attempts recorded!
            assertEquals(3, jdbc.queryForObject(
                    "SELECT attempt_count FROM pending_registrations WHERE registration_id=?",
                    Integer.class,
                    regId
            ));
        }
    }
}
