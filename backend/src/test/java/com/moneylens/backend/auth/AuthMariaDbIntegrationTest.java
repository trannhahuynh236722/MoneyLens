package com.moneylens.backend.auth;

import com.moneylens.backend.qa.QaMariaDbSupport;
import com.moneylens.backend.auth.ratelimit.AuthRateLimitProperties;
import java.net.URI;
import java.net.http.*;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.web.bind.annotation.*;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.mariadb.MariaDBContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Real HTTP/security/repository on disposable QA; fixture is contract-only pending approved DDL. */
@EnabledIfSystemProperty(named = "moneylens.mariadb.qa", matches = "true")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(AuthMariaDbIntegrationTest.QaConfiguration.class)
// Each test gets fresh limiter state without disabling or raising production limits.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class AuthMariaDbIntegrationTest {
    static final String SCHEMA = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    @Container
    static final MariaDBContainer DATABASE = new MariaDBContainer(QaMariaDbSupport.IMAGE)
            .withCommand("--sql-mode=" + QaMariaDbSupport.SQL_MODE)
            .withDatabaseName(SCHEMA).withUsername("qa_auth")
            .withPassword(UUID.randomUUID().toString()).withReuse(false);

    @TestConfiguration(proxyBeanMethods = false)
    static class QaConfiguration {
        @Bean DataSource dataSource() {
            return new AbstractDataSource() {
                @Override public Connection getConnection() throws SQLException {
                    return QaMariaDbSupport.connect(DATABASE, SCHEMA);
                }
                @Override public Connection getConnection(String user, String password) throws SQLException {
                    throw new SQLException("QA credential overrides forbidden");
                }
            };
        }
        @Bean Probe probe() { return new Probe(); }
    }

    // Test-only protected route verifies a real login JWT through the production filter chain.
    @RestController
    static class Probe {
        @GetMapping("/api/qa/auth/principal")
        String principal(Authentication auth) { return auth.getName(); }
    }

    @LocalServerPort int port;
    @Autowired DataSource source;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired AuthRateLimitProperties rateLimits;
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    static final String PASSWORD = "AuthQaPassword123!";
    static final String EMAIL = "auth-qa@example.com";

    @BeforeAll
    static void schema(@Autowired DataSource source) throws Exception {
        try (var connection = source.getConnection()) {
            assertEquals(SCHEMA, connection.getCatalog());
        }
        new ResourceDatabasePopulator(new ClassPathResource("qa/auth-users-contract.sql")).execute(source);
    }
    @BeforeEach void clean() { jdbc.update("DELETE FROM users"); }
    @AfterAll static void closeClient() { HTTP.close(); }

    HttpResponse<String> request(String path, String body, String token) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json");
        if (token != null) builder.header("Authorization", "Bearer " + token);
        if (body == null) builder.GET();
        else builder.POST(HttpRequest.BodyPublishers.ofString(body));
        return HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
    String registration(String name, String email, String password) {
        var values = new HashMap<String, String>();
        values.put("fullName", name); values.put("email", email); values.put("password", password);
        return json.writeValueAsString(values);
    }
    HttpResponse<String> register(String email, String password) throws Exception {
        return request("/api/auth/register", registration(" QA User ", email, password), null);
    }
    HttpResponse<String> login(String email, String password) throws Exception {
        return request("/api/auth/login", registration(null, email, password), null);
    }
    long count() { return jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class); }
    void safeError(HttpResponse<String> response, int status) throws Exception {
        assertEquals(status, response.statusCode());
        for (String secret : List.of(PASSWORD, "password_hash", "SQLException", "jdbc:", "INSERT INTO", "SELECT user_id", "stackTrace", "$2a$", "eyJhb"))
            assertFalse(response.body().contains(secret), secret);
        var body = json.readTree(response.body());
        for (String field : List.of("accessToken", "password", "passwordHash", "trace", "exception", "errors", "message"))
            assertFalse(body.has(field), field);
    }

    @Test void registerPersistsNormalizedUserAndBcryptThenLoginAuthorizes() throws Exception {
        var response = register("AUTH-QA@EXAMPLE.COM", PASSWORD);
        assertEquals(201, response.statusCode());
        JsonNode user = json.readTree(response.body());
        assertEquals(3, user.size());
        assertEquals("QA User", user.get("fullName").asText());
        assertEquals(EMAIL, user.get("email").asText());
        var row = jdbc.queryForMap("SELECT * FROM users");
        assertEquals(user.get("userId").asLong(), ((Number) row.get("user_id")).longValue());
        assertEquals("LOCAL", row.get("auth_provider"));
        assertEquals("ACTIVE", row.get("account_status"));
        String hash = (String) row.get("password_hash");
        assertTrue(hash.startsWith("$2a$12$"));
        assertNotEquals(PASSWORD, hash);
        assertTrue(new BCryptPasswordEncoder().matches(PASSWORD, hash));
        var loggedIn = login("AUTH-QA@EXAMPLE.COM", PASSWORD);
        assertEquals(200, loggedIn.statusCode());
        var body = json.readTree(loggedIn.body());
        assertEquals(6, body.size());
        assertEquals(user.get("userId"), body.get("userId"));
        assertEquals("QA User", body.get("fullName").asText());
        assertEquals(EMAIL, body.get("email").asText());
        assertEquals("Bearer", body.get("tokenType").asText());
        assertEquals(1800, body.get("expiresIn").asLong());
        String token = body.get("accessToken").asText();
        var protectedResponse = request("/api/qa/auth/principal", null, token);
        assertEquals(200, protectedResponse.statusCode());
        assertEquals(user.get("userId").asText(), protectedResponse.body());
        assertFalse(response.body().contains(hash));
        assertFalse(loggedIn.body().contains(hash));
    }

    static Stream<Arguments> invalidRegistration() {
        return Stream.of(
                Arguments.of(null, EMAIL, PASSWORD), Arguments.of(" ", EMAIL, PASSWORD),
                Arguments.of("x".repeat(121), EMAIL, PASSWORD),
                Arguments.of("QA", null, PASSWORD), Arguments.of("QA", "", PASSWORD),
                Arguments.of("QA", "invalid-email", PASSWORD),
                Arguments.of("QA", "x".repeat(139) + "@example.com", PASSWORD),
                Arguments.of("QA", EMAIL, null), Arguments.of("QA", EMAIL, "        "),
                Arguments.of("QA", EMAIL, "1234567"),
                Arguments.of("QA", EMAIL, "x".repeat(73)),
                Arguments.of("QA", EMAIL, "é".repeat(37)));
    }
    @ParameterizedTest @MethodSource("invalidRegistration")
    void invalidRegistrationDoesNotWrite(String name, String email, String password) throws Exception {
        safeError(request("/api/auth/register", registration(name, email, password), null), 400);
        assertEquals(0, count());
    }

    @ParameterizedTest @ValueSource(strings = {"xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx", "éééééééééééééééééééééééééééééééééééé"})
    void accepts72Utf8Bytes(String password) throws Exception {
        assertEquals(72, password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        assertEquals(201, register(EMAIL, password).statusCode());
        assertEquals(200, login(EMAIL, password).statusCode());
    }

    @Test void duplicateNormalizedEmailReturns409WithoutChangingHash() throws Exception {
        assertEquals(201, register(EMAIL, PASSWORD).statusCode());
        String hash = jdbc.queryForObject("SELECT password_hash FROM users", String.class);
        safeError(register("AUTH-QA@EXAMPLE.COM", "OtherPassword123!"), 409);
        assertEquals(1, count());
        assertEquals(hash, jdbc.queryForObject("SELECT password_hash FROM users", String.class));
    }

    @Test void maximumNameAndEmailLengthsPersistAndHashesUseDistinctSalts() throws Exception {
        String longEmail = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(21);
        assertEquals(150, longEmail.length());
        var response = request("/api/auth/register",
                registration("N".repeat(120), longEmail, PASSWORD), null);
        assertEquals(201, response.statusCode());
        assertEquals(200, login(longEmail, PASSWORD).statusCode());
        assertEquals(201, register(EMAIL, PASSWORD).statusCode());
        var hashes = jdbc.queryForList("SELECT password_hash FROM users", String.class);
        assertEquals(2, new HashSet<>(hashes).size());
        assertTrue(hashes.stream().allMatch(hash -> new BCryptPasswordEncoder().matches(PASSWORD, hash)));
    }

    @Test void socialProviderEmailCannotBeRegisteredAsLocal() throws Exception {
        jdbc.update("INSERT INTO users(full_name,email,auth_provider,account_status) VALUES (?,?,?,?)",
                "QA Social", EMAIL, "GOOGLE", "ACTIVE");
        safeError(register("AUTH-QA@EXAMPLE.COM", PASSWORD), 409);
        assertEquals(1, count());
        assertEquals("GOOGLE", jdbc.queryForObject("SELECT auth_provider FROM users", String.class));
        assertNull(jdbc.queryForObject("SELECT password_hash FROM users", String.class));
    }

    @Test void concurrentDuplicateHasOneWinner() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            var gate = new CountDownLatch(1);
            Callable<Integer> task = () -> { gate.await(); return register(EMAIL, PASSWORD).statusCode(); };
            var first = executor.submit(task);
            var second = executor.submit(task);
            gate.countDown();
            var statuses = new ArrayList<>(List.of(first.get(40, TimeUnit.SECONDS), second.get(40, TimeUnit.SECONDS)));
            Collections.sort(statuses);
            assertEquals(List.of(201, 409), statuses);
            assertEquals(1, count());
        }
    }

    @ParameterizedTest @CsvSource({"LOCAL,ACTIVE,true", "LOCAL,DELETED,false", "LOCAL,LOCKED,false", "GOOGLE,ACTIVE,false"})
    void providerAndStatusControlLogin(String provider, String status, boolean allowed) throws Exception {
        jdbc.update("INSERT INTO users(full_name,email,password_hash,auth_provider,account_status) VALUES (?,?,?,?,?)",
                "QA", EMAIL, new BCryptPasswordEncoder(4).encode(PASSWORD), provider, status);
        var response = login(EMAIL, PASSWORD);
        if (allowed) assertEquals(200, response.statusCode());
        else safeError(response, 401);
    }

    @Test void missingWrongNullAndMalformedHashesRejectCredentials() throws Exception {
        safeError(login(EMAIL, PASSWORD), 401);
        assertEquals(201, register(EMAIL, PASSWORD).statusCode());
        safeError(login(EMAIL, "WrongPassword123!"), 401);
        jdbc.update("UPDATE users SET password_hash=NULL");
        safeError(login(EMAIL, PASSWORD), 401);
        jdbc.update("UPDATE users SET password_hash='invalid-hash'");
        safeError(login(EMAIL, PASSWORD), 401);
    }

    @Test void shortNonblankWrongPasswordsKeep401() throws Exception {
        assertEquals(201, register(EMAIL, PASSWORD).statusCode());
        for (String wrong : List.of("x", "1234567", "é".repeat(7), "      x"))
            safeError(login(EMAIL, wrong), 401);
        assertEquals(1, count());
    }

    @Test void productionRateLimitsReturnSafe429AndRetryAfterWithoutChangingOtherContracts() throws Exception {
        assertEquals(10, rateLimits.loginLimit());
        assertEquals(5, rateLimits.registerLimit());
        assertEquals(Duration.ofSeconds(60), rateLimits.window());
        assertEquals(201, register(EMAIL, PASSWORD).statusCode());
        safeError(request("/api/auth/login", "{", null), 400);
        safeError(login(EMAIL, "x"), 401);
        safeError(register(EMAIL, PASSWORD), 409);
        for (int used = 2; used < rateLimits.loginLimit(); used++)
            safeError(login(EMAIL, "x"), 401);
        var blockedLogin = login(EMAIL, PASSWORD);
        safeError(blockedLogin, 429);
        long loginRetry = Long.parseLong(blockedLogin.headers().firstValue("Retry-After").orElseThrow());
        assertTrue(loginRetry > 0 && loginRetry <= 60);
        for (int used = 2; used < rateLimits.registerLimit(); used++)
            safeError(register(EMAIL, PASSWORD), 409);
        var blockedRegister = register("new-qa@example.com", PASSWORD);
        safeError(blockedRegister, 429);
        long registerRetry = Long.parseLong(blockedRegister.headers().firstValue("Retry-After").orElseThrow());
        assertTrue(registerRetry > 0 && registerRetry <= 60);
        assertEquals(1, count());
        assertEquals(401, request("/api/qa/auth/principal", null, null).statusCode());
    }

    static Stream<Arguments> invalidLogin() {
        return Stream.of(Arguments.of(null, PASSWORD), Arguments.of(" ", PASSWORD),
                Arguments.of("bad-email", PASSWORD), Arguments.of("x".repeat(139) + "@example.com", PASSWORD),
                Arguments.of(EMAIL, null), Arguments.of(EMAIL, ""), Arguments.of(EMAIL, " "),
                Arguments.of(EMAIL, "x".repeat(73)), Arguments.of(EMAIL, "é".repeat(36) + "a"));
    }
    @ParameterizedTest @MethodSource("invalidLogin")
    void invalidLoginReturns400(String email, String password) throws Exception {
        safeError(login(email, password), 400);
    }

    @Test void malformedJsonRejectedOnBothPublicEndpoints() throws Exception {
        for (String path : List.of("/api/auth/register", "/api/auth/login"))
            safeError(request(path, "{", null), 400);
        assertEquals(0, count());
    }

    @Test void databaseFailureReturnsSafe500OnBothEndpoints() throws Exception {
        jdbc.execute("RENAME TABLE users TO users_qa_unavailable");
        try {
            safeError(register(EMAIL, PASSWORD), 500);
            safeError(login(EMAIL, PASSWORD), 500);
        } finally {
            jdbc.execute("RENAME TABLE users_qa_unavailable TO users");
        }
        assertEquals(0, count());
    }

    @Test void protectedRouteRejectsAnonymousAndInvalidBearer() throws Exception {
        assertEquals(401, request("/api/qa/auth/principal", null, null).statusCode());
        assertEquals(401, request("/api/qa/auth/principal", null, "invalid-token").statusCode());
    }
}
