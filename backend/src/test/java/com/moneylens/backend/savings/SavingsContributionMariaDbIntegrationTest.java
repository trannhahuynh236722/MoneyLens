package com.moneylens.backend.savings;

import com.moneylens.backend.qa.QaMariaDbSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigDecimal;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Isolated MariaDB 10.4.32 HTTP + InnoDB + DDL QA integration suite for Savings Contributions (MVP-05D4B).
 * Opt-in only (-Dmoneylens.mariadb.qa=true). Never touches port 3306 or moneylens_db.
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
@Import(SavingsContributionMariaDbIntegrationTest.QaConfig.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SavingsContributionMariaDbIntegrationTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    static final Path WALLET_UP = Path.of("docs/migrations/wallets/wallets.up.sql.proposed");
    static final Path ASSIGNMENT_UP = Path.of(
            "docs/migrations/transaction-wallet-assignments/transaction-wallet-assignments.up.sql.proposed");
    static final Path TRANSFERS_UP = Path.of("docs/migrations/wallet-transfers/wallet-transfers.up.sql.proposed");
    static final Path SAVINGS_UP = Path.of("docs/migrations/savings-goals/savings-goals.up.sql.proposed");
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
    @MockitoSpyBean private SavingsGoalRepository goalRepositorySpy;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @BeforeAll
    static void initialize(
            @Autowired DataSource source,
            @Autowired SavingsContributionService contributionService,
            @Autowired SavingsGoalService goalService
    ) throws Exception {
        try (var connection = source.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertTrue(connection.getCatalog().startsWith("moneylens_qa_"));
            assertNotEquals("moneylens_db", connection.getCatalog());
            assertNotEquals(3306, DATABASE.getMappedPort(3306));
        }
        assertTrue(AopUtils.isAopProxy(contributionService),
                "Transactional advice must be active on SavingsContributionService");
        assertTrue(AopUtils.isAopProxy(goalService),
                "Transactional advice must be active on SavingsGoalService");

        new ResourceDatabasePopulator(new ClassPathResource("qa/mariadb-schema.sql")).execute(source);
        executeCommentedSqlScript(source, WALLET_UP);
        executeCommentedSqlScript(source, ASSIGNMENT_UP);
        executeCommentedSqlScript(source, TRANSFERS_UP);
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
        jdbc.update("DROP TRIGGER IF EXISTS trg_qa_fail_contrib_insert");
        jdbc.update("DELETE FROM savings_contributions");
        jdbc.update("DELETE FROM savings_goals");
        jdbc.update("DELETE FROM wallet_transfers");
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

    private long createGoal(long userId, String name, long targetAmount, long initialAmount) throws Exception {
        var res = send("POST", "/api/v1/finance/savings-goals", """
                {
                  "name": "%s",
                  "targetAmount": %d,
                  "initialAmount": %d,
                  "targetDate": "2027-06-30"
                }
                """.formatted(name, targetAmount, initialAmount), jwt(userId));
        assertEquals(201, res.statusCode(), res.body());
        return json.readTree(res.body()).get("goalId").asLong();
    }

    private long createWallet(long userId, String name, long openingBalance) throws Exception {
        var res = send("POST", "/api/v1/finance/wallets", """
                {
                  "name": "%s",
                  "kind": "BANK",
                  "openingBalance": %d
                }
                """.formatted(name, openingBalance), jwt(userId));
        assertEquals(201, res.statusCode(), res.body());
        return json.readTree(res.body()).get("walletId").asLong();
    }

    @Test
    void jwtCrudProgressLifecycleWalletMetadataIsolationAndSqlConstraintsVerified() throws Exception {
        long goalId = createGoal(101L, "Laptop Fund", 10_000_000L, 2_000_000L);
        long otherGoalId = createGoal(202L, "User B Goal", 5_000_000L, 0L);
        long walletA = createWallet(101L, "Vietcombank", 50_000_000L);
        long archivedWalletA = createWallet(101L, "Old Wallet", 1_000_000L);
        assertEquals(200, send("PATCH", "/api/v1/finance/wallets/" + archivedWalletA + "/archive",
                "{\"archived\":true}", jwt(101L)).statusCode());
        long walletB = createWallet(202L, "User B Wallet", 20_000_000L);

        // Baseline transaction + wallet balance snapshot
        jdbc.update("""
                INSERT INTO transactions (user_id, category_id, transaction_type, title, amount, transaction_date)
                VALUES (101, 11, 'EXPENSE', 'Coffee', 50000.00, '2026-11-29 09:00:00')
                """);
        long txCountBefore = jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class);
        long transferCountBefore = jdbc.queryForObject("SELECT COUNT(*) FROM wallet_transfers", Long.class);

        // 1. Missing, invalid, and expired JWT -> 401
        assertEquals(401, send("GET", "/api/v1/finance/savings-goals/" + goalId + "/contributions", null, null).statusCode());
        assertEquals(401, send("GET", "/api/v1/finance/savings-goals/" + goalId + "/contributions", null, "bad").statusCode());
        String expired = jwt(encoder, "101", "moneylens-qa",
                Instant.now().minusSeconds(600), Instant.now().minusSeconds(120));
        assertEquals(401, send("POST", "/api/v1/finance/savings-goals/" + goalId + "/contributions",
                "{\"amount\":100000,\"date\":\"2026-11-29\"}", expired).statusCode());

        // 6-8. Input validation errors -> 400
        for (String badBody : List.of(
                "{\"amount\":0,\"date\":\"2026-11-29\"}",
                "{\"amount\":-1000,\"date\":\"2026-11-29\"}",
                "{\"amount\":100.50,\"date\":\"2026-11-29\"}",
                "{\"amount\":1000000000000000,\"date\":\"2026-11-29\"}",
                "{\"amount\":100000,\"date\":\"2026-02-30\"}",
                "{\"amount\":100000,\"date\":\"2026-2-5\"}",
                "{\"amount\":100000,\"date\":\"2026-11-29\",\"note\":\"" + "x".repeat(501) + "\"}",
                "{\"amount\":100000,\"date\":\"2026-11-29\",\"clientUuid\":\"not-a-uuid\"}",
                "{\"amount\":100000,\"date\":\"2026-11-29\",\"walletId\":0}",
                "{\"amount\":100000,\"date\":\"2026-11-29\",\"userId\":202}"
        )) {
            assertEquals(400, send("POST",
                    "/api/v1/finance/savings-goals/" + goalId + "/contributions", badBody, jwt(101L)).statusCode(),
                    "Expected 400 for: " + badBody);
        }

        // 3, 18-19. Missing/cross-user goal or wallet, and archived wallet rejected
        assertEquals(404, send("POST", "/api/v1/finance/savings-goals/999999/contributions",
                "{\"amount\":100000,\"date\":\"2026-11-29\"}", jwt(101L)).statusCode());
        assertEquals(404, send("POST", "/api/v1/finance/savings-goals/" + otherGoalId + "/contributions",
                "{\"amount\":100000,\"date\":\"2026-11-29\"}", jwt(101L)).statusCode());
        assertEquals(404, send("POST", "/api/v1/finance/savings-goals/" + goalId + "/contributions",
                "{\"amount\":100000,\"date\":\"2026-11-29\",\"walletId\":" + walletB + "}", jwt(101L)).statusCode());
        assertEquals(409, send("POST", "/api/v1/finance/savings-goals/" + goalId + "/contributions",
                "{\"amount\":100000,\"date\":\"2026-11-29\",\"walletId\":" + archivedWalletA + "}", jwt(101L)).statusCode());

        // 2, 9, 19-21. First valid contribution with optional walletId -> updates totalSaved only, wallet untouched
        String uuid1 = "11111111-aaaa-4aaa-8aaa-111111111111";
        var c1Res = send("POST", "/api/v1/finance/savings-goals/" + goalId + "/contributions", """
                {
                  "amount": 3000000,
                  "date": "2026-11-25",
                  "note": "  First deposit  ",
                  "clientUuid": "11111111-AAAA-4AAA-8AAA-111111111111",
                  "walletId": %d
                }
                """.formatted(walletA), jwt(101L));
        assertEquals(201, c1Res.statusCode(), c1Res.body());
        assertEquals("false", c1Res.headers().firstValue("Idempotency-Replayed").orElse(null));
        JsonNode c1 = json.readTree(c1Res.body());
        long c1Id = c1.get("contributionId").asLong();
        assertEquals(goalId, c1.get("goalId").asLong());
        assertEquals(3_000_000L, c1.get("amount").asLong());
        assertEquals("First deposit", c1.get("note").asText());
        assertEquals(uuid1, c1.get("clientUuid").asText());
        assertEquals(walletA, c1.get("walletId").asLong());
        assertFalse(c1.has("userId"));

        // Verify goal progress after first contribution (initial 2M + 3M = 5M / 10M = 50%, initial unchanged)
        JsonNode gAfterC1 = json.readTree(send("GET", "/api/v1/finance/savings-goals/" + goalId, null, jwt(101L)).body());
        assertEquals(2_000_000L, gAfterC1.get("initialAmount").asLong());
        assertEquals(3_000_000L, gAfterC1.get("contributionsAmount").asLong());
        assertEquals(5_000_000L, gAfterC1.get("totalSaved").asLong());
        assertEquals(5_000_000L, gAfterC1.get("remainingAmount").asLong());
        assertEquals(0, new BigDecimal("50.00").compareTo(gAfterC1.get("progress").decimalValue()));
        assertEquals("IN_PROGRESS", gAfterC1.get("status").asText());
        assertEquals("AVAILABLE", gAfterC1.get("calculationStatus").asText());

        // Wallet balance, transactions, and transfers are completely untouched!
        JsonNode wBalAfter = json.readTree(send("GET", "/api/v1/finance/wallets/" + walletA + "/balance", null, jwt(101L)).body());
        assertEquals(50_000_000L, wBalAfter.get("currentBalance").asLong());
        assertEquals(txCountBefore, jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class));
        assertEquals(transferCountBefore, jdbc.queryForObject("SELECT COUNT(*) FROM wallet_transfers", Long.class));

        // 22-24. Idempotent retry, conflicting payload, and same UUID on User 202
        var retryRes = send("POST", "/api/v1/finance/savings-goals/" + goalId + "/contributions", """
                {
                  "amount": 3000000,
                  "date": "2026-11-25",
                  "note": "First deposit",
                  "clientUuid": "11111111-aaaa-4aaa-8aaa-111111111111",
                  "walletId": %d
                }
                """.formatted(walletA), jwt(101L));
        assertEquals(200, retryRes.statusCode(), retryRes.body());
        assertEquals("true", retryRes.headers().firstValue("Idempotency-Replayed").orElse(null));
        assertEquals(c1Id, json.readTree(retryRes.body()).get("contributionId").asLong());

        assertEquals(409, send("POST", "/api/v1/finance/savings-goals/" + goalId + "/contributions", """
                {
                  "amount": 3500000,
                  "date": "2026-11-25",
                  "note": "First deposit",
                  "clientUuid": "11111111-aaaa-4aaa-8aaa-111111111111",
                  "walletId": %d
                }
                """.formatted(walletA), jwt(101L)).statusCode());

        // Same UUID for User 202 succeeds independently
        assertEquals(201, send("POST", "/api/v1/finance/savings-goals/" + otherGoalId + "/contributions", """
                {
                  "amount": 500000,
                  "date": "2026-11-25",
                  "clientUuid": "11111111-aaaa-4aaa-8aaa-111111111111"
                }
                """, jwt(202L)).statusCode());

        // 10-13. Second contribution pushes totalSaved above target (2M + 3M + 6M = 11M >= 10M -> COMPLETED)
        var c2Res = send("POST", "/api/v1/finance/savings-goals/" + goalId + "/contributions", """
                {
                  "amount": 6000000,
                  "date": "2026-11-29",
                  "note": "Bonus",
                  "clientUuid": "22222222-bbbb-4bbb-8bbb-222222222222"
                }
                """, jwt(101L));
        assertEquals(201, c2Res.statusCode(), c2Res.body());
        long c2Id = json.readTree(c2Res.body()).get("contributionId").asLong();

        JsonNode gCompleted = json.readTree(send("GET", "/api/v1/finance/savings-goals/" + goalId, null, jwt(101L)).body());
        assertEquals(9_000_000L, gCompleted.get("contributionsAmount").asLong());
        assertEquals(11_000_000L, gCompleted.get("totalSaved").asLong());
        assertEquals(0L, gCompleted.get("remainingAmount").asLong());
        assertEquals(0, new BigDecimal("100.00").compareTo(gCompleted.get("progress").decimalValue()));
        assertEquals("COMPLETED", gCompleted.get("status").asText());

        // 19 (historical walletId preserved after walletA is archived!)
        assertEquals(200, send("PATCH", "/api/v1/finance/wallets/" + walletA + "/archive",
                "{\"archived\":true}", jwt(101L)).statusCode());
        var getC1AfterWalletArchive = send("GET",
                "/api/v1/finance/savings-goals/" + goalId + "/contributions/" + c1Id, null, jwt(101L));
        assertEquals(200, getC1AfterWalletArchive.statusCode());
        assertEquals(walletA, json.readTree(getC1AfterWalletArchive.body()).get("walletId").asLong());

        // 4, 5, 14, 15. Archive overrides COMPLETED; historical contributions remain visible; new POST rejected; restore recalculates
        assertEquals(200, send("PATCH", "/api/v1/finance/savings-goals/" + goalId + "/archive",
                "{\"archived\":true}", jwt(101L)).statusCode());
        JsonNode gArchived = json.readTree(send("GET", "/api/v1/finance/savings-goals/" + goalId, null, jwt(101L)).body());
        assertEquals("ARCHIVED", gArchived.get("status").asText());
        assertEquals(11_000_000L, gArchived.get("totalSaved").asLong());

        assertEquals(409, send("POST", "/api/v1/finance/savings-goals/" + goalId + "/contributions",
                "{\"amount\":100000,\"date\":\"2026-11-30\"}", jwt(101L)).statusCode());
        JsonNode archivedContribs = json.readTree(
                send("GET", "/api/v1/finance/savings-goals/" + goalId + "/contributions", null, jwt(101L)).body());
        assertEquals(2, archivedContribs.size());
        assertEquals(c2Id, archivedContribs.get(0).get("contributionId").asLong()); // descending date order

        // Restore goal -> recalculates back to COMPLETED
        JsonNode gRestored = json.readTree(send("PATCH", "/api/v1/finance/savings-goals/" + goalId + "/archive",
                "{\"archived\":false}", jwt(101L)).body());
        assertEquals("COMPLETED", gRestored.get("status").asText());

        // 17-18. Cross-user contribution GET/DELETE blocked with 404
        assertEquals(404, send("GET", "/api/v1/finance/savings-goals/" + otherGoalId + "/contributions", null, jwt(101L)).statusCode());
        assertEquals(404, send("GET", "/api/v1/finance/savings-goals/" + goalId + "/contributions/" + c1Id, null, jwt(202L)).statusCode());
        assertEquals(404, send("DELETE", "/api/v1/finance/savings-goals/" + goalId + "/contributions/" + c1Id, null, jwt(202L)).statusCode());

        // 28-30. Soft delete c2 -> excluded from list & totalSaved, recalculates COMPLETED -> IN_PROGRESS, repeated DELETE -> 404, retry UUID -> 409
        assertEquals(204, send("DELETE",
                "/api/v1/finance/savings-goals/" + goalId + "/contributions/" + c2Id, null, jwt(101L)).statusCode());
        assertEquals(404, send("DELETE",
                "/api/v1/finance/savings-goals/" + goalId + "/contributions/" + c2Id, null, jwt(101L)).statusCode());
        assertEquals(404, send("GET",
                "/api/v1/finance/savings-goals/" + goalId + "/contributions/" + c2Id, null, jwt(101L)).statusCode());

        // Parent goal still exists and recalculated back to IN_PROGRESS (2M + 3M = 5M / 10M)
        JsonNode gAfterDelete = json.readTree(send("GET", "/api/v1/finance/savings-goals/" + goalId, null, jwt(101L)).body());
        assertEquals(3_000_000L, gAfterDelete.get("contributionsAmount").asLong());
        assertEquals(5_000_000L, gAfterDelete.get("totalSaved").asLong());
        assertEquals(5_000_000L, gAfterDelete.get("remainingAmount").asLong());
        assertEquals("IN_PROGRESS", gAfterDelete.get("status").asText());

        // Retry with deleted contribution's UUID -> 409 Conflict (never silently recreated)
        assertEquals(409, send("POST", "/api/v1/finance/savings-goals/" + goalId + "/contributions", """
                {
                  "amount": 6000000,
                  "date": "2026-11-29",
                  "note": "Bonus",
                  "clientUuid": "22222222-bbbb-4bbb-8bbb-222222222222"
                }
                """, jwt(101L)).statusCode());

        // Wallet & transaction counts remain completely untouched after delete
        JsonNode wBalFinal = json.readTree(send("GET", "/api/v1/finance/wallets/" + walletA + "/balance", null, jwt(101L)).body());
        assertEquals(50_000_000L, wBalFinal.get("currentBalance").asLong());
        assertEquals(txCountBefore, jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class));
        assertEquals(transferCountBefore, jdbc.queryForObject("SELECT COUNT(*) FROM wallet_transfers", Long.class));

        // 32. Direct MariaDB SQL ownership and CHECK constraint verification
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO savings_contributions (user_id, goal_id, amount, contribution_date)
                VALUES (101, ?, 1000, '2026-11-29')
                """, otherGoalId)); // cross-user goal FK fk_sc_goal
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO savings_contributions (user_id, goal_id, amount, contribution_date, wallet_id)
                VALUES (101, ?, 1000, '2026-11-29', ?)
                """, goalId, walletB)); // cross-user wallet FK fk_sc_wallet
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO savings_contributions (user_id, goal_id, client_uuid, amount, contribution_date)
                VALUES (101, ?, ?, 1000, '2026-11-29')
                """, goalId, uuid1)); // uq_sc_user_client_uuid
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO savings_contributions (user_id, goal_id, amount, contribution_date)
                VALUES (101, ?, 0, '2026-11-29')
                """, goalId)); // chk_sc_amount
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO savings_contributions (user_id, goal_id, client_uuid, amount, contribution_date)
                VALUES (101, ?, 'INVALID-UUID', 1000, '2026-11-29')
                """, goalId)); // chk_sc_client_uuid
        // Null wallet_id succeeds with MATCH SIMPLE composite FK
        assertEquals(1, jdbc.update("""
                INSERT INTO savings_contributions (user_id, goal_id, amount, contribution_date, wallet_id)
                VALUES (101, ?, 1000, '2026-11-29', NULL)
                """, goalId));

        assertTrue(SERVER_ERRORS.isEmpty(), () -> "Unexpected server errors: " + SERVER_ERRORS);
    }

    @Test
    void concurrencyRacesRollbackNPlusOneAndOverflowVerifiedOnMariaDb() throws Exception {
        long goalId = createGoal(101L, "Concurrent Goal", 50_000_000L, 1_000_000L);

        // 25. 8-thread concurrent duplicate POST with same clientUuid -> exactly 1 created, 7 replayed
        String concurrentUuid = "cccccccc-1111-4111-8111-111111111111";
        String concurrentBody = """
                {
                  "amount": 2500000,
                  "date": "2026-11-29",
                  "note": "Concurrent deposit",
                  "clientUuid": "%s"
                }
                """.formatted(concurrentUuid);
        var pool = Executors.newFixedThreadPool(8);
        try {
            var ready = new CountDownLatch(8);
            var start = new CountDownLatch(1);
            List<Callable<HttpResponse<String>>> tasks = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                tasks.add(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/savings-goals/" + goalId + "/contributions",
                            concurrentBody, jwt(101L));
                });
            }
            var futures = tasks.stream().map(pool::submit).toList();
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();

            int createdCount = 0;
            int replayedCount = 0;
            for (var f : futures) {
                var res = f.get(20, TimeUnit.SECONDS);
                if (res.statusCode() == 201) createdCount++;
                else if (res.statusCode() == 200) replayedCount++;
                else fail("Unexpected concurrent status: " + res.statusCode() + " " + res.body());
            }
            assertEquals(1, createdCount);
            assertEquals(7, replayedCount);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM savings_contributions WHERE user_id = 101 AND client_uuid = ?",
                Integer.class, concurrentUuid));

        // 26. Contribution POST vs Goal Archive race across 10 iterations
        var pairPool = Executors.newFixedThreadPool(2);
        try {
            for (int iter = 0; iter < 10; iter++) {
                long raceGoalId = createGoal(101L, "ArchiveRace " + iter, 10_000_000L, 0L);
                var ready = new CountDownLatch(2);
                var go = new CountDownLatch(1);
                var contribFuture = pairPool.submit(() -> {
                    ready.countDown();
                    assertTrue(go.await(10, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/savings-goals/" + raceGoalId + "/contributions",
                            "{\"amount\":1000000,\"date\":\"2026-11-29\"}", jwt(101L));
                });
                var archiveFuture = pairPool.submit(() -> {
                    ready.countDown();
                    assertTrue(go.await(10, TimeUnit.SECONDS));
                    return send("PATCH", "/api/v1/finance/savings-goals/" + raceGoalId + "/archive",
                            "{\"archived\":true}", jwt(101L));
                });
                assertTrue(ready.await(10, TimeUnit.SECONDS));
                go.countDown();

                var cRes = contribFuture.get(20, TimeUnit.SECONDS);
                var aRes = archiveFuture.get(20, TimeUnit.SECONDS);
                assertEquals(200, aRes.statusCode(), aRes.body());
                assertTrue(cRes.statusCode() == 201 || cRes.statusCode() == 409,
                        "Expected 201 or 409 during archive race, got: " + cRes.statusCode() + " " + cRes.body());

                long expectedTotal = cRes.statusCode() == 201 ? 1_000_000L : 0L;
                JsonNode goalState = json.readTree(
                        send("GET", "/api/v1/finance/savings-goals/" + raceGoalId, null, jwt(101L)).body());
                assertEquals("ARCHIVED", goalState.get("status").asText());
                assertEquals(expectedTotal, goalState.get("totalSaved").asLong());
            }

            // 27. Contribution POST vs Goal Update race across 10 iterations -> zero lost totals
            long updateGoalId = createGoal(101L, "UpdateRace Base", 100_000_000L, 0L);
            for (int iter = 0; iter < 10; iter++) {
                final int idx = iter;
                var ready = new CountDownLatch(2);
                var go = new CountDownLatch(1);
                var contribFuture = pairPool.submit(() -> {
                    ready.countDown();
                    assertTrue(go.await(10, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/savings-goals/" + updateGoalId + "/contributions",
                            "{\"amount\":500000,\"date\":\"2026-11-29\"}", jwt(101L));
                });
                var updateFuture = pairPool.submit(() -> {
                    ready.countDown();
                    assertTrue(go.await(10, TimeUnit.SECONDS));
                    return send("PUT", "/api/v1/finance/savings-goals/" + updateGoalId,
                            "{\"name\":\"UpdateRace " + idx + "\",\"targetAmount\":" + (100_000_000L + idx)
                                    + ",\"targetDate\":\"2027-06-30\"}",
                            jwt(101L));
                });
                assertTrue(ready.await(10, TimeUnit.SECONDS));
                go.countDown();

                assertEquals(201, contribFuture.get(20, TimeUnit.SECONDS).statusCode());
                assertEquals(200, updateFuture.get(20, TimeUnit.SECONDS).statusCode());
            }
            JsonNode afterUpdates = json.readTree(
                    send("GET", "/api/v1/finance/savings-goals/" + updateGoalId, null, jwt(101L)).body());
            assertEquals(5_000_000L, afterUpdates.get("contributionsAmount").asLong());
            assertEquals(5_000_000L, afterUpdates.get("totalSaved").asLong());
        } finally {
            pairPool.shutdownNow();
        }

        // 31. Trigger rollback on failed contribution insertion
        int beforeFailCount = jdbc.queryForObject("SELECT COUNT(*) FROM savings_contributions", Integer.class);
        jdbc.execute("""
                CREATE TRIGGER trg_qa_fail_contrib_insert
                BEFORE INSERT ON savings_contributions
                FOR EACH ROW
                BEGIN
                    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Simulated contribution DB failure';
                END
                """);
        try {
            var failRes = send("POST", "/api/v1/finance/savings-goals/" + goalId + "/contributions",
                    "{\"amount\":100000,\"date\":\"2026-11-29\"}", jwt(101L));
            assertEquals(500, failRes.statusCode());
            assertEquals(1, SERVER_ERRORS.size());
            assertTrue(SERVER_ERRORS.get(0).contains("Simulated contribution DB failure"));
            SERVER_ERRORS.clear();
        } finally {
            jdbc.update("DROP TRIGGER IF EXISTS trg_qa_fail_contrib_insert");
        }
        assertEquals(beforeFailCount, jdbc.queryForObject("SELECT COUNT(*) FROM savings_contributions", Integer.class));

        // 34. Verify multi-goal GET executes exactly 1 repository query (no N+1 across multiple goals)
        for (int g = 0; g < 5; g++) {
            long gid = createGoal(101L, "MultiGoal " + g, 10_000_000L, 0L);
            assertEquals(201, send("POST", "/api/v1/finance/savings-goals/" + gid + "/contributions",
                    "{\"amount\":" + ((g + 1) * 100_000L) + ",\"date\":\"2026-11-29\"}", jwt(101L)).statusCode());
        }
        clearInvocations(goalRepositorySpy);
        var listRes = send("GET", "/api/v1/finance/savings-goals", null, jwt(101L));
        assertEquals(200, listRes.statusCode());
        assertTrue(json.readTree(listRes.body()).size() >= 5);
        verify(goalRepositorySpy, times(1)).findByUserId(eq(101L), any());

        // 16. Overflow detection in real MariaDB (SUM(amount) > Long.MAX_VALUE -> UNAVAILABLE_OVERFLOW)
        long overflowGoalId = createGoal(101L, "Overflow Goal", 999_999_999_999_999L, 0L);
        jdbc.update("""
                INSERT INTO savings_contributions (user_id, goal_id, amount, contribution_date)
                SELECT 101, ?, 999999999999999, '2026-11-29'
                FROM (SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
                      UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) a
                CROSS JOIN (SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
                      UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) b
                CROSS JOIN (SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
                      UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) c
                CROSS JOIN (SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
                      UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) d
                LIMIT 9225
                """, overflowGoalId);

        JsonNode overflowGoal = json.readTree(
                send("GET", "/api/v1/finance/savings-goals/" + overflowGoalId, null, jwt(101L)).body());
        assertEquals("UNAVAILABLE_OVERFLOW", overflowGoal.get("calculationStatus").asText());
        assertFalse(overflowGoal.get("calculationMessage").asText().isBlank());
        assertTrue(overflowGoal.get("contributionsAmount").isNull());
        assertTrue(overflowGoal.get("totalSaved").isNull());
        assertTrue(overflowGoal.get("remainingAmount").isNull());
        assertTrue(overflowGoal.get("progress").isNull());
        assertTrue(overflowGoal.get("progressRatio").isNull());
        assertEquals("COMPLETED", overflowGoal.get("status").asText());

        // New POST onto overflowed goal is also safely rejected (409)
        assertEquals(409, send("POST", "/api/v1/finance/savings-goals/" + overflowGoalId + "/contributions",
                "{\"amount\":1000,\"date\":\"2026-11-29\"}", jwt(101L)).statusCode());

        // 39. Migration UP -> DOWN -> UP inside disposable QA container
        executeCommentedSqlScript(dataSource, CONTRIBUTIONS_DOWN);
        assertTrue(jdbc.queryForList("SHOW TABLES LIKE 'savings_contributions'").isEmpty());
        executeRawSqlStatements(dataSource, Files.readString(CONTRIBUTIONS_PREFLIGHT));
        executeCommentedSqlScript(dataSource, CONTRIBUTIONS_UP);
        assertEquals(1, jdbc.queryForList("SHOW TABLES LIKE 'savings_contributions'").size());

        long postRecreateGoal = createGoal(101L, "Post Recreate", 5_000_000L, 0L);
        assertEquals(201, send("POST", "/api/v1/finance/savings-goals/" + postRecreateGoal + "/contributions",
                "{\"amount\":500000,\"date\":\"2026-11-29\"}", jwt(101L)).statusCode());

        assertTrue(SERVER_ERRORS.isEmpty(), () -> "Unexpected server errors: " + SERVER_ERRORS);
    }
}
