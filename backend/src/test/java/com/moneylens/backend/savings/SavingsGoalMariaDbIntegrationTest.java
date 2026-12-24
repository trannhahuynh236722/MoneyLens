package com.moneylens.backend.savings;

import com.moneylens.backend.qa.QaMariaDbSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Isolated MariaDB 10.4.32 HTTP + InnoDB + DDL QA integration suite for Savings Goals (MVP-05D4A).
 * Opt-in only (-Dmoneylens.mariadb.qa=true). Never touches port 3306 or moneylens_db.
 * Applies only the baseline QA schema and savings-goals migration proposal.
 */
@EnabledIfSystemProperty(named = "moneylens.mariadb.qa", matches = "true")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-qa",
        "spring.sql.init.mode=never",
        "server.error.include-message=never",
        "server.error.include-stacktrace=never",
        "spring.web.error.include-message=never",
        "spring.web.error.include-stacktrace=never"
})
@Import(SavingsGoalMariaDbIntegrationTest.QaConfig.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SavingsGoalMariaDbIntegrationTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    static final Path WALLET_UP = Path.of("docs/migrations/wallets/wallets.up.sql.proposed");
    static final Path ASSIGNMENT_UP = Path.of(
            "docs/migrations/transaction-wallet-assignments/transaction-wallet-assignments.up.sql.proposed");
    static final Path SAVINGS_UP = Path.of("docs/migrations/savings-goals/savings-goals.up.sql.proposed");
    static final Path SAVINGS_DOWN = Path.of("docs/migrations/savings-goals/savings-goals.down.sql.proposed");
    static final Path SAVINGS_PREFLIGHT = Path.of(
            "docs/migrations/savings-goals/savings-goals.preflight.readonly.sql");
    static final Path CONTRIBUTIONS_UP = Path.of(
            "docs/migrations/savings-contributions/savings-contributions.up.sql.proposed");
    static final Path CONTRIBUTIONS_DOWN = Path.of(
            "docs/migrations/savings-contributions/savings-contributions.down.sql.proposed");
    static final Path CONTRIBUTIONS_PREFLIGHT = Path.of(
            "docs/migrations/savings-contributions/savings-contributions.preflight.readonly.sql");

    static final CopyOnWriteArrayList<String> SERVER_ERRORS = new CopyOnWriteArrayList<>();

    @Container
    static final MariaDBContainer DATABASE = new MariaDBContainer(QaMariaDbSupport.IMAGE)
            .withCommand("--sql-mode=" + QaMariaDbSupport.SQL_MODE)
            .withDatabaseName(QA_DATABASE)
            .withUsername("qa_user")
            .withPassword(UUID.randomUUID().toString())
            .withReuse(false);

    @TestConfiguration(proxyBeanMethods = false)
    static class QaConfig {
        @Bean
        DataSource dataSource() {
            return new AbstractDataSource() {
                @Override
                public Connection getConnection() throws SQLException {
                    try {
                        return QaMariaDbSupport.connect(DATABASE, QA_DATABASE);
                    } catch (SQLException ex) {
                        SERVER_ERRORS.add("DataSource.getConnection SQLException: " + stackTrace(ex));
                        throw ex;
                    }
                }

                @Override
                public Connection getConnection(String username, String password) throws SQLException {
                    throw new SQLException("QA datasource credential overrides are forbidden");
                }
            };
        }

        @Bean
        RecordingExceptionResolver recordingExceptionResolver() {
            return new RecordingExceptionResolver();
        }
    }

    static class RecordingExceptionResolver implements HandlerExceptionResolver, Ordered {
        @Override
        public int getOrder() {
            return Ordered.HIGHEST_PRECEDENCE;
        }

        @Override
        public ModelAndView resolveException(
                HttpServletRequest request,
                HttpServletResponse response,
                Object handler,
                Exception ex
        ) {
            boolean expectedClient4xx = ex instanceof ResponseStatusException
                    || (ex instanceof org.springframework.web.ErrorResponse er
                        && er.getStatusCode().is4xxClientError())
                    || ex instanceof org.springframework.http.converter.HttpMessageConversionException;
            if (!expectedClient4xx) {
                SERVER_ERRORS.add(request.getMethod() + " " + request.getRequestURI()
                        + " -> " + ex.getClass().getName() + ": " + ex.getMessage() + "\n" + stackTrace(ex));
            }
            return null;
        }
    }

    private static String stackTrace(Throwable t) {
        var sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }

    @LocalServerPort private int port;
    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JwtEncoder encoder;
    @Autowired private ObjectMapper json;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @BeforeAll
    static void initialize(
            @Autowired DataSource source,
            @Autowired SavingsGoalService service
    ) throws Exception {
        try (var connection = source.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertNotEquals("moneylens_db", connection.getCatalog());
            assertNotEquals(3306, DATABASE.getMappedPort(3306));
        }
        assertTrue(AopUtils.isAopProxy(service), "Transactional advice must be active on SavingsGoalService");

        new ResourceDatabasePopulator(new ClassPathResource("qa/mariadb-schema.sql")).execute(source);
        executeCommentedSqlScript(source, WALLET_UP);
        executeCommentedSqlScript(source, ASSIGNMENT_UP);
        executeRawSqlStatements(source, Files.readString(SAVINGS_PREFLIGHT));
        executeCommentedSqlScript(source, SAVINGS_UP);
        executeRawSqlStatements(source, Files.readString(CONTRIBUTIONS_PREFLIGHT));
        executeCommentedSqlScript(source, CONTRIBUTIONS_UP);
    }

    @BeforeEach
    void resetQaFixture() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertTrue(DATABASE.isRunning());
        }
        SERVER_ERRORS.clear();
        jdbc.update("DROP TRIGGER IF EXISTS trg_qa_fail_savings_insert");
        jdbc.update("DELETE FROM savings_contributions");
        jdbc.update("DELETE FROM savings_goals");
        jdbc.update("DELETE FROM transaction_wallet_assignments");
        jdbc.update("DELETE FROM transactions");
        jdbc.update("DELETE FROM wallets");
        jdbc.update("DELETE FROM categories");
        jdbc.update("DELETE FROM users");
        jdbc.update("INSERT INTO users(user_id) VALUES (101), (202)");
        jdbc.update("""
                INSERT INTO categories(category_id,user_id,name,type,icon_key,color_hex,is_default,is_active) VALUES
                 (10,NULL,'QA shared expense','EXPENSE','food','#FFE9CF',0,1),
                 (11,101,'QA own expense','EXPENSE','food','#E3F1FF',0,1)
                """);
    }

    @AfterAll
    static void closeHttpClient() {
        HTTP.close();
    }

    private static void executeCommentedSqlScript(DataSource source, Path path) throws Exception {
        String raw = Files.readString(path);
        int start = raw.indexOf("/*");
        int end = raw.lastIndexOf("*/");
        assertTrue(start >= 0 && end > start, "Expected commented SQL block in " + path);
        executeRawSqlStatements(source, raw.substring(start + 2, end).trim());
    }

    private static void executeRawSqlStatements(DataSource source, String sqlBlock) throws Exception {
        try (var connection = source.getConnection();
             var statement = connection.createStatement()) {
            for (String stmt : sqlBlock.split(";")) {
                String trimmed = stmt.strip();
                if (!trimmed.isEmpty() && !trimmed.startsWith("--")) {
                    statement.execute(trimmed);
                }
            }
        }
    }

    private String jwt(long userId) {
        Instant now = Instant.now();
        return jwt(encoder, Long.toString(userId), "moneylens-qa", now.minusSeconds(60), now.plusSeconds(600));
    }

    private String jwt(JwtEncoder signer, String subject, String issuer, Instant issuedAt, Instant expiresAt) {
        return signer.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(),
                JwtClaimsSet.builder()
                        .issuer(issuer)
                        .subject(subject)
                        .issuedAt(issuedAt)
                        .expiresAt(expiresAt)
                        .build()
        )).getTokenValue();
    }

    private HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20));
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            builder.method(method, HttpRequest.BodyPublishers.ofString(body));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void jwtValidationCrudArchiveRestoreOwnershipAndSqlConstraintsVerified() throws Exception {
        // 1-3. Missing, invalid, and expired JWT rejected with 401
        assertEquals(401, send("GET", "/api/v1/finance/savings-goals", null, null).statusCode());
        assertEquals(401, send("GET", "/api/v1/finance/savings-goals", null, "not-a-jwt").statusCode());
        String expired = jwt(encoder, "101", "moneylens-qa",
                Instant.now().minusSeconds(600), Instant.now().minusSeconds(120));
        assertEquals(401, send("GET", "/api/v1/finance/savings-goals", null, expired).statusCode());

        // Seed unrelated transaction for User 101 to verify Savings Goals never create or mutate transactions
        jdbc.update("""
                INSERT INTO transactions (user_id, category_id, transaction_type, title, amount, transaction_date)
                VALUES (101, 11, 'EXPENSE', 'Baseline Expense', 50000.00, '2026-11-29 10:00:00')
                """);
        int txCountBefore = jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Integer.class);
        assertEquals(1, txCountBefore);

        // Verify unrelated transfer table is not unnecessarily applied and contributions starts empty
        assertTrue(jdbc.queryForList("SHOW TABLES LIKE 'wallet_transfers'").isEmpty());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM savings_contributions", Integer.class));

        // 4. Create valid goal
        String uuidA = "aaaaaaaa-1111-4111-8111-111111111111";
        var createRes = send("POST", "/api/v1/finance/savings-goals", """
                {
                  "name": "  Emergency Fund  ",
                  "targetAmount": 10000000,
                  "initialAmount": 2500000,
                  "targetDate": "2027-06-30",
                  "iconKey": "wallet",
                  "color": 4,
                  "note": "  6 months cushion  ",
                  "clientUuid": "AAAAAAAA-1111-4111-8111-111111111111"
                }
                """, jwt(101));
        assertEquals(201, createRes.statusCode(), createRes.body());
        assertEquals("false", createRes.headers().firstValue("Idempotency-Replayed").orElse(null));
        JsonNode created = json.readTree(createRes.body());
        long goalId = created.get("goalId").asLong();
        assertEquals("Emergency Fund", created.get("name").asText());
        assertEquals(10_000_000L, created.get("targetAmount").asLong());
        assertEquals(2_500_000L, created.get("initialAmount").asLong());
        assertEquals(2_500_000L, created.get("totalSaved").asLong());
        assertEquals(7_500_000L, created.get("remainingAmount").asLong());
        assertEquals(0, new java.math.BigDecimal("25.00").compareTo(created.get("progress").decimalValue()));
        assertEquals("IN_PROGRESS", created.get("status").asText());
        assertEquals("2027-06-30", created.get("targetDate").asText());
        assertEquals("wallet", created.get("iconKey").asText());
        assertEquals(4, created.get("color").asInt());
        assertEquals("#E3F3ED", created.get("colorHex").asText());
        assertEquals("6 months cushion", created.get("note").asText());
        assertFalse(created.get("archived").asBoolean());
        assertFalse(created.has("userId"));

        // 29-31. Same UUID retry, conflicting payload, and cross-user UUID isolation
        var retryRes = send("POST", "/api/v1/finance/savings-goals", """
                {
                  "name": "Emergency Fund",
                  "targetAmount": 10000000,
                  "initialAmount": 2500000,
                  "targetDate": "2027-06-30",
                  "iconKey": "wallet",
                  "color": 4,
                  "note": "6 months cushion",
                  "clientUuid": "aaaaaaaa-1111-4111-8111-111111111111"
                }
                """, jwt(101));
        assertEquals(200, retryRes.statusCode(), retryRes.body());
        assertEquals("true", retryRes.headers().firstValue("Idempotency-Replayed").orElse(null));
        assertEquals(goalId, json.readTree(retryRes.body()).get("goalId").asLong());

        var conflictRes = send("POST", "/api/v1/finance/savings-goals", """
                {
                  "name": "Emergency Fund Changed",
                  "targetAmount": 10000000,
                  "initialAmount": 2500000,
                  "targetDate": "2027-06-30",
                  "iconKey": "wallet",
                  "color": 4,
                  "note": "6 months cushion",
                  "clientUuid": "aaaaaaaa-1111-4111-8111-111111111111"
                }
                """, jwt(101));
        assertEquals(409, conflictRes.statusCode());

        // Same client UUID for User 202 succeeds independently
        var userBCreateRes = send("POST", "/api/v1/finance/savings-goals", """
                {
                  "name": "User B Goal",
                  "targetAmount": 3000000,
                  "initialAmount": 0,
                  "targetDate": "2027-09-01",
                  "clientUuid": "aaaaaaaa-1111-4111-8111-111111111111"
                }
                """, jwt(202));
        assertEquals(201, userBCreateRes.statusCode(), userBCreateRes.body());
        long userBGoalId = json.readTree(userBCreateRes.body()).get("goalId").asLong();
        assertNotEquals(goalId, userBGoalId);

        // 5-6. List own goals & get details (User 101 sees only own goal)
        var listOwn = send("GET", "/api/v1/finance/savings-goals", null, jwt(101));
        assertEquals(200, listOwn.statusCode());
        JsonNode listJson = json.readTree(listOwn.body());
        assertEquals(1, listJson.size());
        assertEquals(goalId, listJson.get(0).get("goalId").asLong());

        var getOwn = send("GET", "/api/v1/finance/savings-goals/" + goalId, null, jwt(101));
        assertEquals(200, getOwn.statusCode());
        assertEquals(goalId, json.readTree(getOwn.body()).get("goalId").asLong());

        // 11-13. Cross-user read, update, archive blocked with 404
        assertEquals(404, send("GET", "/api/v1/finance/savings-goals/" + userBGoalId, null, jwt(101)).statusCode());
        assertEquals(404, send("PUT", "/api/v1/finance/savings-goals/" + userBGoalId, """
                {"name":"Hijack","targetAmount":1000,"targetDate":"2027-01-01"}
                """, jwt(101)).statusCode());
        assertEquals(404, send("PATCH", "/api/v1/finance/savings-goals/" + userBGoalId + "/archive", """
                {"archived":true}
                """, jwt(101)).statusCode());

        // 7. Update goal metadata
        var updateRes = send("PUT", "/api/v1/finance/savings-goals/" + goalId, """
                {
                  "name": "Emergency Fund Plus",
                  "targetAmount": 12000000,
                  "targetDate": "2027-12-31",
                  "iconKey": "house",
                  "color": 5,
                  "note": "Updated target"
                }
                """, jwt(101));
        assertEquals(200, updateRes.statusCode(), updateRes.body());
        JsonNode updated = json.readTree(updateRes.body());
        assertEquals("Emergency Fund Plus", updated.get("name").asText());
        assertEquals(12_000_000L, updated.get("targetAmount").asLong());
        assertEquals(2_500_000L, updated.get("initialAmount").asLong()); // preserved when omitted
        assertEquals(9_500_000L, updated.get("remainingAmount").asLong());
        assertEquals("house", updated.get("iconKey").asText());
        assertEquals(5, updated.get("color").asInt());

        // 8-10. Archive, verify readable & filterable, then restore
        var archiveRes = send("PATCH", "/api/v1/finance/savings-goals/" + goalId + "/archive",
                "{\"archived\":true}", jwt(101));
        assertEquals(200, archiveRes.statusCode(), archiveRes.body());
        assertTrue(json.readTree(archiveRes.body()).get("archived").asBoolean());
        assertEquals("ARCHIVED", json.readTree(archiveRes.body()).get("status").asText());

        // Default active list excludes archived; explicit filters include it
        assertEquals(0, json.readTree(send("GET", "/api/v1/finance/savings-goals", null, jwt(101)).body()).size());
        assertEquals(1, json.readTree(send("GET", "/api/v1/finance/savings-goals?includeArchived=true", null, jwt(101)).body()).size());
        assertEquals(1, json.readTree(send("GET", "/api/v1/finance/savings-goals?archived=true", null, jwt(101)).body()).size());
        assertEquals(1, json.readTree(send("GET", "/api/v1/finance/savings-goals?status=ARCHIVED", null, jwt(101)).body()).size());
        assertEquals(200, send("GET", "/api/v1/finance/savings-goals/" + goalId, null, jwt(101)).statusCode());

        var restoreRes = send("PATCH", "/api/v1/finance/savings-goals/" + goalId + "/archive",
                "{\"archived\":false}", jwt(101));
        assertEquals(200, restoreRes.statusCode());
        assertFalse(json.readTree(restoreRes.body()).get("archived").asBoolean());
        assertEquals("IN_PROGRESS", json.readTree(restoreRes.body()).get("status").asText());

        // Physical deletion is intentionally unsupported
        assertEquals(405, send("DELETE", "/api/v1/finance/savings-goals/" + goalId, null, jwt(101)).statusCode());

        // Direct SQL constraint verification on MariaDB 10.4.32
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO savings_goals (user_id, client_uuid, name, target_amount, initial_amount, target_date)
                VALUES (101, ?, 'Dup UUID', 1000, 0, '2027-01-01')
                """, uuidA));
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO savings_goals (user_id, name, target_amount, initial_amount, target_date)
                VALUES (101, '   ', 1000, 0, '2027-01-01')
                """));
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO savings_goals (user_id, name, target_amount, initial_amount, target_date)
                VALUES (101, 'Zero Target', 0, 0, '2027-01-01')
                """));
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO savings_goals (user_id, name, target_amount, initial_amount, target_date)
                VALUES (101, 'Neg Init', 1000, -1, '2027-01-01')
                """));
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO savings_goals (user_id, name, target_amount, initial_amount, target_date, color_index)
                VALUES (101, 'Bad Color', 1000, 0, '2027-01-01', 7)
                """));

        assertEquals(txCountBefore, jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Integer.class));
        assertTrue(SERVER_ERRORS.isEmpty(), () -> "Unexpected server errors: " + SERVER_ERRORS);
    }

    @Test
    void validationBoundariesAndProgressStatusDerivationsVerified() throws Exception {
        // 14-19, 27-28. Invalid request payloads -> 400
        for (String invalidBody : List.of(
                "{\"name\":\"   \",\"targetAmount\":1000,\"targetDate\":\"2027-01-01\"}",
                "{\"name\":\"" + "x".repeat(51) + "\",\"targetAmount\":1000,\"targetDate\":\"2027-01-01\"}",
                "{\"name\":\"BadDate\",\"targetAmount\":1000,\"targetDate\":\"2026-02-30\"}",
                "{\"name\":\"BadTarget\",\"targetAmount\":0,\"targetDate\":\"2027-01-01\"}",
                "{\"name\":\"NegInit\",\"targetAmount\":1000,\"initialAmount\":-5,\"targetDate\":\"2027-01-01\"}",
                "{\"name\":\"FracTarget\",\"targetAmount\":1000.50,\"targetDate\":\"2027-01-01\"}",
                "{\"name\":\"FracInit\",\"targetAmount\":1000,\"initialAmount\":10.25,\"targetDate\":\"2027-01-01\"}",
                "{\"name\":\"OverflowTarget\",\"targetAmount\":1000000000000000,\"targetDate\":\"2027-01-01\"}",
                "{\"name\":\"BadIcon\",\"targetAmount\":1000,\"targetDate\":\"2027-01-01\",\"iconKey\":\"bad|icon\"}",
                "{\"name\":\"BadColor\",\"targetAmount\":1000,\"targetDate\":\"2027-01-01\",\"color\":7}",
                "{\"name\":\"LongNote\",\"targetAmount\":1000,\"targetDate\":\"2027-01-01\",\"note\":\"" + "n".repeat(501) + "\"}"
        )) {
            var res = send("POST", "/api/v1/finance/savings-goals", invalidBody, jwt(101));
            assertEquals(400, res.statusCode(), "Expected 400 for body: " + invalidBody + " got " + res.body());
        }

        // 20, 23. Max valid amount & 0% progress
        var maxRes = send("POST", "/api/v1/finance/savings-goals", """
                {
                  "name": "Max Target",
                  "targetAmount": 999999999999999,
                  "initialAmount": 0,
                  "targetDate": "2030-01-01"
                }
                """, jwt(101));
        assertEquals(201, maxRes.statusCode(), maxRes.body());
        JsonNode maxNode = json.readTree(maxRes.body());
        assertEquals(999_999_999_999_999L, maxNode.get("targetAmount").asLong());
        assertEquals(999_999_999_999_999L, maxNode.get("remainingAmount").asLong());
        assertEquals(0, new java.math.BigDecimal("0.00").compareTo(maxNode.get("progress").decimalValue()));
        assertEquals("IN_PROGRESS", maxNode.get("status").asText());

        // 21, 24-25. Initial equal to target -> 100%, remaining 0, COMPLETED
        var eqRes = send("POST", "/api/v1/finance/savings-goals", """
                {
                  "name": "Already Equal",
                  "targetAmount": 5000000,
                  "initialAmount": 5000000,
                  "targetDate": "2027-03-01"
                }
                """, jwt(101));
        assertEquals(201, eqRes.statusCode(), eqRes.body());
        JsonNode eqNode = json.readTree(eqRes.body());
        assertEquals(0L, eqNode.get("remainingAmount").asLong());
        assertEquals(0, new java.math.BigDecimal("100.00").compareTo(eqNode.get("progress").decimalValue()));
        assertEquals("COMPLETED", eqNode.get("status").asText());

        // 22, 26. Initial greater than target -> 100%, remaining 0, COMPLETED, and ARCHIVED overrides COMPLETED
        var gtRes = send("POST", "/api/v1/finance/savings-goals", """
                {
                  "name": "Already Exceeded",
                  "targetAmount": 5000000,
                  "initialAmount": 8000000,
                  "targetDate": "2027-03-01"
                }
                """, jwt(101));
        assertEquals(201, gtRes.statusCode(), gtRes.body());
        JsonNode gtNode = json.readTree(gtRes.body());
        long gtId = gtNode.get("goalId").asLong();
        assertEquals(8_000_000L, gtNode.get("totalSaved").asLong());
        assertEquals(0L, gtNode.get("remainingAmount").asLong());
        assertEquals(0, new java.math.BigDecimal("100.00").compareTo(gtNode.get("progress").decimalValue()));
        assertEquals("COMPLETED", gtNode.get("status").asText());

        var archivedDone = send("PATCH", "/api/v1/finance/savings-goals/" + gtId + "/archive",
                "{\"archived\":true}", jwt(101));
        assertEquals(200, archivedDone.statusCode());
        assertEquals("ARCHIVED", json.readTree(archivedDone.body()).get("status").asText());
        assertTrue(SERVER_ERRORS.isEmpty(), () -> "Unexpected server errors: " + SERVER_ERRORS);
    }

    @Test
    void concurrentDuplicateCreateUpdateVsArchiveRollbackAndMigrationUpDownUpVerified() throws Exception {
        // 32. 8 concurrent duplicate create requests with the same clientUuid
        String concurrentUuid = "cccccccc-1111-4111-8111-111111111111";
        String concurrentBody = """
                {
                  "name": "Concurrent Goal",
                  "targetAmount": 2000000,
                  "initialAmount": 500000,
                  "targetDate": "2027-05-01",
                  "iconKey": "target",
                  "color": 0,
                  "note": "Same payload",
                  "clientUuid": "cccccccc-1111-4111-8111-111111111111"
                }
                """;
        var pool = Executors.newFixedThreadPool(8);
        try {
            var ready = new CountDownLatch(8);
            var start = new CountDownLatch(1);
            List<Callable<HttpResponse<String>>> tasks = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                tasks.add(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/savings-goals", concurrentBody, jwt(101));
                });
            }
            var futures = tasks.stream().map(pool::submit).toList();
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();

            int createdCount = 0;
            int replayedCount = 0;
            for (var f : futures) {
                var res = f.get(20, TimeUnit.SECONDS);
                if (res.statusCode() == 201) {
                    createdCount++;
                } else if (res.statusCode() == 200) {
                    replayedCount++;
                } else {
                    fail("Unexpected status during concurrent duplicate create: " + res.statusCode() + " " + res.body());
                }
            }
            assertEquals(1, createdCount);
            assertEquals(7, replayedCount);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM savings_goals WHERE user_id = 101 AND client_uuid = ?",
                Integer.class, concurrentUuid));

        // 33. Concurrent update vs archive across 10 iterations (zero deadlocks, zero 5xx, both mutations preserved)
        var targetRes = send("POST", "/api/v1/finance/savings-goals", """
                {"name":"Race Base","targetAmount":1000000,"targetDate":"2027-10-10"}
                """, jwt(101));
        assertEquals(201, targetRes.statusCode());
        long raceGoalId = json.readTree(targetRes.body()).get("goalId").asLong();

        var pairPool = Executors.newFixedThreadPool(2);
        try {
            for (int iter = 0; iter < 10; iter++) {
                final int idx = iter;
                final boolean archiveState = (iter % 2 == 0);
                var ready = new CountDownLatch(2);
                var go = new CountDownLatch(1);
                var updateFuture = pairPool.submit(() -> {
                    ready.countDown();
                    assertTrue(go.await(10, TimeUnit.SECONDS));
                    return send("PUT", "/api/v1/finance/savings-goals/" + raceGoalId,
                            "{\"name\":\"Race Updated " + idx + "\",\"targetAmount\":" + (1_000_000L + idx)
                                    + ",\"targetDate\":\"2027-10-10\"}",
                            jwt(101));
                });
                var archiveFuture = pairPool.submit(() -> {
                    ready.countDown();
                    assertTrue(go.await(10, TimeUnit.SECONDS));
                    return send("PATCH", "/api/v1/finance/savings-goals/" + raceGoalId + "/archive",
                            "{\"archived\":" + archiveState + "}", jwt(101));
                });
                assertTrue(ready.await(10, TimeUnit.SECONDS));
                go.countDown();

                var uRes = updateFuture.get(20, TimeUnit.SECONDS);
                var aRes = archiveFuture.get(20, TimeUnit.SECONDS);
                assertEquals(200, uRes.statusCode(), uRes.body());
                assertEquals(200, aRes.statusCode(), aRes.body());

                var latest = json.readTree(send("GET", "/api/v1/finance/savings-goals/" + raceGoalId, null, jwt(101)).body());
                assertEquals("Race Updated " + idx, latest.get("name").asText());
                assertEquals(1_000_000L + idx, latest.get("targetAmount").asLong());
                assertEquals(archiveState, latest.get("archived").asBoolean());
            }
        } finally {
            pairPool.shutdownNow();
        }

        // 34. Rollback on failed mutation via MariaDB trigger
        int beforeFailCount = jdbc.queryForObject("SELECT COUNT(*) FROM savings_goals", Integer.class);
        jdbc.execute("""
                CREATE TRIGGER trg_qa_fail_savings_insert
                BEFORE INSERT ON savings_goals
                FOR EACH ROW
                BEGIN
                    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Simulated DB failure';
                END
                """);
        try {
            var failRes = send("POST", "/api/v1/finance/savings-goals", """
                    {"name":"Should Rollback","targetAmount":100000,"targetDate":"2027-11-11"}
                    """, jwt(101));
            assertEquals(500, failRes.statusCode());
            assertEquals(1, SERVER_ERRORS.size());
            assertTrue(SERVER_ERRORS.get(0).contains("Simulated DB failure"));
            SERVER_ERRORS.clear();
        } finally {
            jdbc.update("DROP TRIGGER IF EXISTS trg_qa_fail_savings_insert");
        }
        assertEquals(beforeFailCount, jdbc.queryForObject("SELECT COUNT(*) FROM savings_goals", Integer.class));

        // 43. Migration UP -> DOWN -> UP inside disposable QA container (drop child savings_contributions first)
        executeCommentedSqlScript(dataSource, CONTRIBUTIONS_DOWN);
        executeCommentedSqlScript(dataSource, SAVINGS_DOWN);
        assertTrue(jdbc.queryForList("SHOW TABLES LIKE 'savings_goals'").isEmpty());
        executeRawSqlStatements(dataSource, Files.readString(SAVINGS_PREFLIGHT));
        executeCommentedSqlScript(dataSource, SAVINGS_UP);
        executeRawSqlStatements(dataSource, Files.readString(CONTRIBUTIONS_PREFLIGHT));
        executeCommentedSqlScript(dataSource, CONTRIBUTIONS_UP);
        assertEquals(1, jdbc.queryForList("SHOW TABLES LIKE 'savings_goals'").size());
        assertEquals(1, jdbc.queryForList("SHOW TABLES LIKE 'savings_contributions'").size());

        // Re-verify post-recreate goal creation still works
        var postUpRes = send("POST", "/api/v1/finance/savings-goals", """
                {"name":"Post Re-Up","targetAmount":500000,"targetDate":"2028-01-01"}
                """, jwt(101));
        assertEquals(201, postUpRes.statusCode(), postUpRes.body());
        assertTrue(SERVER_ERRORS.isEmpty(), () -> "Unexpected server errors: " + SERVER_ERRORS);
    }
}
