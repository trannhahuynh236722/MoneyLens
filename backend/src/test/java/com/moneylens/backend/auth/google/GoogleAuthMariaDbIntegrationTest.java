package com.moneylens.backend.auth.google;

import com.moneylens.backend.qa.QaMariaDbSupport;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;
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

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "moneylens.mariadb.qa", matches = "true")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(GoogleAuthMariaDbIntegrationTest.QaConfiguration.class)
@TestPropertySource(properties = {
        "moneylens.auth.google.enabled=true",
        "moneylens.auth.google.client-id=test-server-client-id.apps.googleusercontent.com",
        "moneylens.auth.rate-limit.login-limit=5"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class GoogleAuthMariaDbIntegrationTest {

    static final String SCHEMA = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final MariaDBContainer DATABASE = new MariaDBContainer(QaMariaDbSupport.IMAGE)
            .withCommand("--sql-mode=" + QaMariaDbSupport.SQL_MODE)
            .withDatabaseName(SCHEMA)
            .withUsername("qa_google_auth")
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

        @Bean
        @Primary
        GoogleTokenVerifier qaGoogleTokenVerifier() {
            return idToken -> switch (idToken) {
                case "token-new-user" -> new GoogleIdTokenClaims(
                        "google-sub-new-001", "new.google@example.com", true, "New Google User", "https://photo.url/1"
                );
                case "token-relogin" -> new GoogleIdTokenClaims(
                        "google-sub-relogin-002", "relogin.google@example.com", true, "Relogin User", null
                );
                case "token-local-collision" -> new GoogleIdTokenClaims(
                        "google-sub-local-collision", "local.collision@example.com", true, "Local Collision", null
                );
                case "token-sub-collision" -> new GoogleIdTokenClaims(
                        "google-sub-different", "existing.google@example.com", true, "Sub Collision", null
                );
                case "token-locked" -> new GoogleIdTokenClaims(
                        "google-sub-locked", "locked.google@example.com", true, "Locked User", null
                );
                case "token-deleted" -> new GoogleIdTokenClaims(
                        "google-sub-deleted", "deleted.google@example.com", true, "Deleted User", null
                );
                case "token-concurrent" -> new GoogleIdTokenClaims(
                        "google-sub-concurrent-999", "concurrent@example.com", true, "Concurrent User", null
                );
                case "token-rate-limit" -> new GoogleIdTokenClaims(
                        "google-sub-rate-limit", "ratelimit@example.com", true, "Rate Limit User", null
                );
                default -> throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid Google ID Token");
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

    static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @BeforeAll
    static void schema(@Autowired DataSource source) throws Exception {
        try (var connection = source.getConnection()) {
            assertEquals(SCHEMA, connection.getCatalog());
            assertNotEquals(3306, DATABASE.getMappedPort(3306));
        }
        new ResourceDatabasePopulator(new ClassPathResource("qa/auth-users-contract.sql")).execute(source);
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM users");
    }

    @AfterAll
    static void closeClient() {
        HTTP.close();
    }

    private HttpResponse<String> postGoogleAuth(String idToken) throws Exception {
        String body = json.writeValueAsString(Map.of("idToken", idToken));
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/api/auth/google"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @DisplayName("New Google user creation returns 200, JWT and saves to MariaDB")
    void testNewGoogleUserCreation_Returns200AndSavesToMariaDb() throws Exception {
        HttpResponse<String> response = postGoogleAuth("token-new-user");
        assertEquals(200, response.statusCode());

        JsonNode tree = json.readTree(response.body());
        assertTrue(tree.has("userId"));
        assertTrue(tree.has("accessToken"));
        assertEquals("Bearer", tree.get("tokenType").asText());
        assertEquals("New Google User", tree.get("fullName").asText());
        assertEquals("new.google@example.com", tree.get("email").asText());

        long userId = tree.get("userId").asLong();

        // Verify MariaDB state
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT * FROM users WHERE user_id = ?", userId
        );
        assertEquals("GOOGLE", row.get("auth_provider"));
        assertNull(row.get("password_hash"));
        assertEquals("google-sub-new-001", row.get("google_id"));
        assertEquals("new.google@example.com", row.get("email"));
        assertEquals("ACTIVE", row.get("account_status"));
    }

    @Test
    @DisplayName("Existing Google user re-login returns 200 with same user ID")
    void testExistingGoogleUserRelogin_ReturnsSameUserId() throws Exception {
        jdbc.update(
                "INSERT INTO users (full_name, email, password_hash, auth_provider, google_id, account_status) VALUES (?, ?, NULL, 'GOOGLE', ?, 'ACTIVE')",
                "Relogin User", "relogin.google@example.com", "google-sub-relogin-002"
        );
        Long existingUserId = jdbc.queryForObject(
                "SELECT user_id FROM users WHERE google_id = ?", Long.class, "google-sub-relogin-002"
        );

        HttpResponse<String> response = postGoogleAuth("token-relogin");
        assertEquals(200, response.statusCode());

        JsonNode tree = json.readTree(response.body());
        assertEquals(existingUserId.longValue(), tree.get("userId").asLong());

        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class);
        assertEquals(1, count);
    }

    @Test
    @DisplayName("Collision with existing LOCAL user returns 409 Conflict without altering LOCAL user")
    void testEmailCollisionWithLocalUser_Returns409AndPreservesLocalAccount() throws Exception {
        String originalPasswordHash = "$2a$12$someSecureBcryptPasswordHashHere";
        jdbc.update(
                "INSERT INTO users (full_name, email, password_hash, auth_provider, google_id, account_status) VALUES (?, ?, ?, 'LOCAL', NULL, 'ACTIVE')",
                "Local User", "local.collision@example.com", originalPasswordHash
        );

        HttpResponse<String> response = postGoogleAuth("token-local-collision");
        assertEquals(409, response.statusCode());

        // Verify LOCAL user was NOT modified, hijacked, or linked
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT * FROM users WHERE email = ?", "local.collision@example.com"
        );
        assertEquals("LOCAL", row.get("auth_provider"));
        assertEquals(originalPasswordHash, row.get("password_hash"));
        assertNull(row.get("google_id"));
    }

    @Test
    @DisplayName("Email collision with different Google sub returns 409 Conflict")
    void testEmailCollisionWithDifferentGoogleSub_Returns409() throws Exception {
        jdbc.update(
                "INSERT INTO users (full_name, email, password_hash, auth_provider, google_id, account_status) VALUES (?, ?, NULL, 'GOOGLE', ?, 'ACTIVE')",
                "Original Google", "existing.google@example.com", "google-sub-original"
        );

        HttpResponse<String> response = postGoogleAuth("token-sub-collision");
        assertEquals(409, response.statusCode());
    }

    @Test
    @DisplayName("Locked Google account returns 403 Forbidden")
    void testLockedGoogleUser_Returns403() throws Exception {
        jdbc.update(
                "INSERT INTO users (full_name, email, password_hash, auth_provider, google_id, account_status) VALUES (?, ?, NULL, 'GOOGLE', ?, 'LOCKED')",
                "Locked User", "locked.google@example.com", "google-sub-locked"
        );

        HttpResponse<String> response = postGoogleAuth("token-locked");
        assertEquals(403, response.statusCode());
    }

    @Test
    @DisplayName("Deleted Google account returns 403 Forbidden")
    void testDeletedGoogleUser_Returns403() throws Exception {
        jdbc.update(
                "INSERT INTO users (full_name, email, password_hash, auth_provider, google_id, account_status) VALUES (?, ?, NULL, 'GOOGLE', ?, 'DELETED')",
                "Deleted User", "deleted.google@example.com", "google-sub-deleted"
        );

        HttpResponse<String> response = postGoogleAuth("token-deleted");
        assertEquals(403, response.statusCode());
    }

    @Test
    @DisplayName("Concurrent duplicate Google creations: race condition handled gracefully with exactly 1 row")
    void testConcurrentDuplicateGoogleCreations_HandlesRaceCondition() throws Exception {
        int threads = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(executor.submit(() -> {
                startLatch.await();
                return postGoogleAuth("token-concurrent");
            }));
        }

        startLatch.countDown();
        executor.shutdown();
        assertTrue(executor.awaitTermination(15, TimeUnit.SECONDS));

        for (Future<HttpResponse<String>> f : futures) {
            HttpResponse<String> resp = f.get();
            assertEquals(200, resp.statusCode());
            JsonNode tree = json.readTree(resp.body());
            assertTrue(tree.has("accessToken"));
        }

        // Verify exactly one user row in MariaDB
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM users WHERE google_id = ?", Integer.class, "google-sub-concurrent-999"
        );
        assertEquals(1, count);
    }

    @Test
    @DisplayName("Rate limiting rejects after exceeding login limit (returns 429 Too Many Requests)")
    void testRateLimiting_RejectsAfterExceedingThreshold() throws Exception {
        // Limit is 5
        for (int i = 0; i < 5; i++) {
            HttpResponse<String> resp = postGoogleAuth("token-rate-limit");
            assertEquals(200, resp.statusCode());
        }

        // 6th request triggers rate limit
        HttpResponse<String> rateLimited = postGoogleAuth("token-rate-limit");
        assertEquals(429, rateLimited.statusCode());
        assertTrue(rateLimited.headers().firstValue("Retry-After").isPresent());
    }

    @Test
    @DisplayName("Invalid Google ID token returns 401 Unauthorized")
    void testInvalidToken_Returns401() throws Exception {
        HttpResponse<String> resp = postGoogleAuth("bad-unrecognized-token");
        assertEquals(401, resp.statusCode());
    }
}
