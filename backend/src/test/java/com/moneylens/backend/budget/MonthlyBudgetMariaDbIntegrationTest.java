package com.moneylens.backend.budget;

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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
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
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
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
 * Isolated MariaDB 10.4.32 HTTP + InnoDB + Concurrency QA integration suite for Monthly Budgets (MVP-05D3C).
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
@Import(MonthlyBudgetMariaDbIntegrationTest.QaConfig.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MonthlyBudgetMariaDbIntegrationTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    static final Path WALLET_UP = Path.of("docs/migrations/wallets/wallets.up.sql.proposed");
    static final Path ASSIGNMENT_UP = Path.of(
            "docs/migrations/transaction-wallet-assignments/transaction-wallet-assignments.up.sql.proposed");
    static final Path TRANSFERS_UP = Path.of("docs/migrations/wallet-transfers/wallet-transfers.up.sql.proposed");
    static final Path BUDGETS_UP = Path.of("docs/migrations/monthly-budgets/monthly-budgets.up.sql.proposed");
    static final Path BUDGETS_DOWN = Path.of("docs/migrations/monthly-budgets/monthly-budgets.down.sql.proposed");
    static final Path BUDGETS_PREFLIGHT = Path.of(
            "docs/migrations/monthly-budgets/monthly-budgets.preflight.readonly.sql");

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
                        SERVER_ERRORS.add("DataSource SQLException: " + stackTrace(ex));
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
            if (!(ex instanceof ResponseStatusException)) {
                SERVER_ERRORS.add(request.getMethod() + " " + request.getRequestURI()
                        + " -> " + ex.getClass().getName() + ": " + ex.getMessage());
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
            @Autowired MonthlyBudgetService budgetService
    ) throws Exception {
        try (var connection = source.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertNotEquals("moneylens_db", connection.getCatalog());
            assertNotEquals(3306, DATABASE.getMappedPort(3306));
        }
        assertTrue(AopUtils.isAopProxy(budgetService),
                "Transactional advice must be active on MonthlyBudgetService");

        // Exact migration dependency order:
        new ResourceDatabasePopulator(new ClassPathResource("qa/mariadb-schema.sql")).execute(source);
        executeCommentedSqlScript(source, WALLET_UP);
        executeCommentedSqlScript(source, ASSIGNMENT_UP);
        executeCommentedSqlScript(source, TRANSFERS_UP);
        executeRawSqlStatements(source, Files.readString(BUDGETS_PREFLIGHT));
        executeCommentedSqlScript(source, BUDGETS_UP);
    }

    @BeforeEach
    void resetQaFixture() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertTrue(DATABASE.isRunning());
        }
        SERVER_ERRORS.clear();
        jdbc.update("DROP TRIGGER IF EXISTS trg_qa_fail_budget_insert");
        jdbc.update("DELETE FROM monthly_budgets");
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
                 (11,101,'QA own expense','EXPENSE','food','#E3F1FF',0,1),
                 (12,202,'QA other expense','EXPENSE','car','#FBE2EC',0,1),
                 (13,101,'QA inactive expense','EXPENSE','other',NULL,0,0),
                 (14,101,'QA own income','INCOME','wallet','#E3F3ED',0,1)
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

    private long createTransaction(
            long userId,
            String type,
            String title,
            String amount,
            String dateTime,
            Long categoryId
    ) throws Exception {
        var res = send("POST", "/api/transactions",
                String.format(
                        "{\"transactionType\":\"%s\",\"title\":\"%s\",\"amount\":%s,\"transactionDate\":\"%s\",\"categoryId\":%s}",
                        type, title, amount, dateTime, categoryId == null ? "null" : categoryId.toString()),
                jwt(userId));
        assertEquals(201, res.statusCode(), res.body());
        return json.readTree(res.body()).get("transactionId").asLong();
    }

    private long createWallet(long userId, String name, String kind, long openingBalance) throws Exception {
        var res = send("POST", "/api/v1/finance/wallets",
                String.format("{\"name\":\"%s\",\"kind\":\"%s\",\"openingBalance\":%d}", name, kind, openingBalance),
                jwt(userId));
        assertEquals(201, res.statusCode(), res.body());
        return json.readTree(res.body()).get("walletId").asLong();
    }

    @Test
    void jwtValidationCrudCategoryOwnershipSqlConstraintsAndArchivePreservationVerified() throws Exception {
        // 1-2. Missing and invalid JWT
        assertEquals(401, send("GET", "/api/v1/finance/budgets", null, null).statusCode());
        assertEquals(401, send("GET", "/api/v1/finance/budgets/summary?month=2026-11", null, null).statusCode());
        assertEquals(401, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"limitAmount\":500000}", null).statusCode());
        byte[] otherKey = new byte[32];
        java.util.Arrays.fill(otherKey, (byte) 7);
        var otherSigner = new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(
                new SecretKeySpec(otherKey, "HmacSHA256")));
        for (String bad : List.of(
                "not-a-jwt",
                jwt(encoder, "101", "moneylens-qa", Instant.now().minusSeconds(600), Instant.now().minusSeconds(120)),
                jwt(otherSigner, "101", "moneylens-qa", Instant.now().minusSeconds(60), Instant.now().plusSeconds(600)),
                jwt(encoder, "101", "wrong-issuer", Instant.now().minusSeconds(60), Instant.now().plusSeconds(600))
        )) {
            assertEquals(401, send("GET", "/api/v1/finance/budgets", null, bad).statusCode());
        }

        // 8-11, 16-17. Validation rejections
        assertEquals(400, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-13\",\"limitAmount\":500000}", jwt(101L)).statusCode());
        assertEquals(400, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-1\",\"limitAmount\":500000}", jwt(101L)).statusCode());
        assertEquals(404, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"categoryId\":99999,\"limitAmount\":500000}", jwt(101L)).statusCode());
        assertEquals(400, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"categoryId\":14,\"limitAmount\":500000}", jwt(101L)).statusCode());
        var crossCatRes = send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"categoryId\":12,\"limitAmount\":500000}", jwt(101L));
        assertEquals(404, crossCatRes.statusCode());
        assertFalse(crossCatRes.body().contains("QA other expense"));
        assertEquals(409, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"categoryId\":13,\"limitAmount\":500000}", jwt(101L)).statusCode());
        assertEquals(400, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"limitAmount\":0}", jwt(101L)).statusCode());
        assertEquals(400, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"limitAmount\":-100}", jwt(101L)).statusCode());
        assertEquals(400, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"limitAmount\":1000000000000000}", jwt(101L)).statusCode());
        assertEquals(400, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"limitAmount\":500000.50}", jwt(101L)).statusCode());

        // 3, 4, 12. Create overall budget + system EXPENSE category budget + private EXPENSE category budget
        var ovCreate = send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"limitAmount\":5000000,\"note\":\"  November overall  \"}", jwt(101L));
        assertEquals(201, ovCreate.statusCode());
        JsonNode ovJson = json.readTree(ovCreate.body());
        long ovId = ovJson.get("budgetId").asLong();
        assertEquals("OVERALL", ovJson.get("scope").asText());
        assertTrue(ovJson.get("categoryId").isNull());
        assertEquals(5000000L, ovJson.get("limitAmount").asLong());
        assertEquals("November overall", ovJson.get("note").asText());
        assertFalse(ovJson.has("userId"));

        var sysCreate = send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"categoryId\":10,\"limitAmount\":2000000}", jwt(101L));
        assertEquals(201, sysCreate.statusCode());
        JsonNode sysJson = json.readTree(sysCreate.body());
        long sysBudgetId = sysJson.get("budgetId").asLong();
        assertTrue(sysJson.get("categorySystem").asBoolean());

        var ownCreate = send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"categoryId\":11,\"limitAmount\":1000000}", jwt(101L));
        assertEquals(201, ownCreate.statusCode());
        long ownBudgetId = json.readTree(ownCreate.body()).get("budgetId").asLong();

        // 13, 14. Duplicate overall and duplicate category budgets rejected (409)
        assertEquals(409, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"limitAmount\":6000000}", jwt(101L)).statusCode());
        assertEquals(409, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"categoryId\":10,\"limitAmount\":2500000}", jwt(101L)).statusCode());

        // Direct SQL integrity guarantees:
        // a) Duplicate NULL overall budget rejected by uq_mb_user_month_scope
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO monthly_budgets (user_id, budget_month, category_id, category_owner_scope, limit_amount) VALUES (101, '2026-11', NULL, NULL, 999)"));
        // b) Cross-user category reference rejected by fk_mb_category_owner / chk_mb_category_scope
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO monthly_budgets (user_id, budget_month, category_id, category_owner_scope, limit_amount) VALUES (101, '2026-12', 12, 0, 999)"));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO monthly_budgets (user_id, budget_month, category_id, category_owner_scope, limit_amount) VALUES (101, '2026-12', 12, 101, 999)"));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO monthly_budgets (user_id, budget_month, category_id, category_owner_scope, limit_amount) VALUES (101, '2026-12', 12, 202, 999)"));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO monthly_budgets (user_id, budget_month, category_id, category_owner_scope, limit_amount) VALUES (101, '2026-12', 12, NULL, 999)"));
        // c) CHECK constraints on limit and month
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO monthly_budgets (user_id, budget_month, category_id, category_owner_scope, limit_amount) VALUES (101, '2026-13', NULL, NULL, 100)"));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO monthly_budgets (user_id, budget_month, category_id, category_owner_scope, limit_amount) VALUES (101, '2026-12', NULL, NULL, 0)"));

        // 5, 6, 7. List, Get, Cross-user isolation, Update, Delete
        var list = json.readTree(send("GET", "/api/v1/finance/budgets?month=2026-11", null, jwt(101L)).body());
        assertEquals(3, list.size());
        assertEquals(200, send("GET", "/api/v1/finance/budgets/" + ovId, null, jwt(101L)).statusCode());
        assertEquals(404, send("GET", "/api/v1/finance/budgets/" + ovId, null, jwt(202L)).statusCode());
        assertEquals(404, send("PUT", "/api/v1/finance/budgets/" + ovId,
                "{\"limitAmount\":9999999}", jwt(202L)).statusCode());
        assertEquals(404, send("DELETE", "/api/v1/finance/budgets/" + ovId, null, jwt(202L)).statusCode());

        var upd = send("PUT", "/api/v1/finance/budgets/" + ovId,
                "{\"limitAmount\":5500000,\"note\":\"Updated note\"}", jwt(101L));
        assertEquals(200, upd.statusCode());
        assertEquals(5500000L, json.readTree(upd.body()).get("limitAmount").asLong());
        assertEquals("Updated note", json.readTree(upd.body()).get("note").asText());

        // 33. Archive category 11 AFTER budget creation -> budget remains readable, updatable & active=false
        assertEquals(200, send("PATCH", "/api/v1/finance/categories/11/archive",
                "{\"archived\":true}", jwt(101L)).statusCode());
        var afterArchGet = json.readTree(send("GET", "/api/v1/finance/budgets/" + ownBudgetId, null, jwt(101L)).body());
        assertTrue(afterArchGet.get("categoryArchived").asBoolean());
        assertFalse(afterArchGet.get("categoryActive").asBoolean());
        assertEquals(200, send("PUT", "/api/v1/finance/budgets/" + ownBudgetId,
                "{\"limitAmount\":1200000}", jwt(101L)).statusCode());

        // Delete system category budget
        assertEquals(204, send("DELETE", "/api/v1/finance/budgets/" + sysBudgetId, null, jwt(101L)).statusCode());
        assertEquals(404, send("GET", "/api/v1/finance/budgets/" + sysBudgetId, null, jwt(101L)).statusCode());
        assertTrue(SERVER_ERRORS.isEmpty(), "Unexpected server errors: " + SERVER_ERRORS);
    }

    @Test
    void spendingAccuracyBoundariesFractionalAndNonMutationInvariantsVerified() throws Exception {
        // 18-19. No configured budgets & empty spending month -> no fabricated defaults
        var noBudgets = json.readTree(send("GET", "/api/v1/finance/budgets/summary?month=2026-11", null, jwt(101L)).body());
        assertEquals("AVAILABLE", noBudgets.get("overallSpendingStatus").asText());
        assertEquals(0L, noBudgets.get("totalExpense").asLong());
        assertTrue(noBudgets.get("overallBudget").isNull());
        assertEquals(0, noBudgets.get("categoryBudgets").size());

        // Configure budgets for 2026-11 (overall 1,000,000, cat 10 limit 500,000, cat 11 limit 200,000)
        // Overall limit MUST stay 1,000,000 (NOT 1,000,000 + 500,000 + 200,000)
        assertEquals(201, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"limitAmount\":1000000}", jwt(101L)).statusCode());
        assertEquals(201, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"categoryId\":10,\"limitAmount\":500000}", jwt(101L)).statusCode());
        assertEquals(201, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"categoryId\":11,\"limitAmount\":200000}", jwt(101L)).statusCode());

        // Wallets + transfer (24, 34, 35)
        long w1 = createWallet(101L, "Cash", "CASH", 2000000L);
        long w2 = createWallet(101L, "Bank", "BANK", 500000L);
        assertEquals(201, send("POST", "/api/v1/finance/wallet-transfers",
                "{\"fromWalletId\":" + w1 + ",\"toWalletId\":" + w2 + ",\"amount\":300000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                jwt(101L)).statusCode());

        // Transactions in 2026-11:
        // - First second of month (cat 10, assigned to w1): 250,000
        long txFirst = createTransaction(101L, "EXPENSE", "First sec", "250000.00", "2026-11-01T00:00:00", 10L);
        assertEquals(200, send("PUT", "/api/v1/finance/transactions/" + txFirst + "/wallet",
                "{\"walletId\":" + w1 + "}", jwt(101L)).statusCode());
        // - Last second of month (cat 10, UNASSIGNED to any wallet): 250,000 -> cat 10 total = 500,000 (100% fully spent)
        createTransaction(101L, "EXPENSE", "Last sec unassigned", "250000.00", "2026-11-30T23:59:59", 10L);
        // - Cat 11 over-budget: 300,000 -> cat 11 = 150%, remaining -100,000, overspent 100,000
        createTransaction(101L, "EXPENSE", "Cat 11 over", "300000.00", "2026-11-15T12:00:00", 11L);
        // - NULL category expense (included in overall & uncategorizedExpense): 100,000
        createTransaction(101L, "EXPENSE", "Null cat", "100000.00", "2026-11-20T09:30:00", null);
        // - INCOME (excluded): 5,000,000
        createTransaction(101L, "INCOME", "Salary", "5000000.00", "2026-11-05T10:00:00", 14L);
        // - Soft-deleted EXPENSE (excluded): 999,000
        long txDel = createTransaction(101L, "EXPENSE", "Deleted", "999000.00", "2026-11-12T10:00:00", 10L);
        assertEquals(204, send("DELETE", "/api/transactions/" + txDel, null, jwt(101L)).statusCode());
        // - Next month boundary (excluded from 2026-11, counted in 2026-12): 400,000
        createTransaction(101L, "EXPENSE", "Dec 1 start", "400000.00", "2026-12-01T00:00:00", 10L);
        // - Previous month boundary (excluded): 400,000
        createTransaction(101L, "EXPENSE", "Oct 31 end", "400000.00", "2026-10-31T23:59:59", 10L);
        // - Cross-user expense (excluded): 888,000
        createTransaction(202L, "EXPENSE", "User 202", "888000.00", "2026-11-15T12:00:00", 12L);

        // Year boundary & leap year transactions (27)
        createTransaction(101L, "EXPENSE", "Dec 31", "111000.00", "2026-12-31T23:59:59", 10L);
        createTransaction(101L, "EXPENSE", "Jan 1", "222000.00", "2027-01-01T00:00:00", 10L);
        createTransaction(101L, "EXPENSE", "Leap day", "333000.00", "2024-02-29T23:59:59", 10L);
        createTransaction(101L, "EXPENSE", "Mar 1 2024", "444000.00", "2024-03-01T00:00:00", 10L);

        long txCountBefore = jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class);
        long bal1Before = json.readTree(send("GET", "/api/v1/finance/wallets/" + w1 + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong();
        long bal2Before = json.readTree(send("GET", "/api/v1/finance/wallets/" + w2 + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong();

        // Check 2026-11 summary: total = 250k + 250k + 300k + 100k = 900,000 (90% nearLimit!)
        var nov = json.readTree(send("GET", "/api/v1/finance/budgets/summary?month=2026-11", null, jwt(101L)).body());
        assertEquals("AVAILABLE", nov.get("overallSpendingStatus").asText());
        assertEquals(900000L, nov.get("totalExpense").asLong());
        assertEquals(100000L, nov.get("uncategorizedExpense").asLong());
        assertEquals(4L, nov.get("expenseTransactionCount").asLong());

        var ov = nov.get("overallBudget");
        assertEquals(1000000L, ov.get("limitAmount").asLong());
        assertEquals(900000L, ov.get("spentAmount").asLong());
        assertEquals(100000L, ov.get("remainingAmount").asLong());
        assertEquals(0L, ov.get("overspentAmount").asLong());
        assertEquals(90L, ov.get("usagePercent").asLong());
        assertTrue(ov.get("nearLimit").asBoolean());
        assertFalse(ov.get("overspent").asBoolean());

        var cat10 = nov.get("categoryBudgets").get(0);
        assertEquals(10L, cat10.get("categoryId").asLong());
        assertEquals(500000L, cat10.get("spentAmount").asLong());
        assertEquals(0L, cat10.get("remainingAmount").asLong());
        assertEquals(100L, cat10.get("usagePercent").asLong());
        assertTrue(cat10.get("nearLimit").asBoolean());
        assertFalse(cat10.get("overspent").asBoolean());

        var cat11 = nov.get("categoryBudgets").get(1);
        assertEquals(11L, cat11.get("categoryId").asLong());
        assertEquals(300000L, cat11.get("spentAmount").asLong());
        assertEquals(-100000L, cat11.get("remainingAmount").asLong());
        assertEquals(100000L, cat11.get("overspentAmount").asLong());
        assertEquals(150L, cat11.get("usagePercent").asLong());
        assertTrue(cat11.get("overspent").asBoolean());

        // Archive cat 11 AFTER transactions & budget -> summary remains readable and accurate
        assertEquals(200, send("PATCH", "/api/v1/finance/categories/11/archive",
                "{\"archived\":true}", jwt(101L)).statusCode());
        var novAfterArchive = json.readTree(send("GET", "/api/v1/finance/budgets/summary?month=2026-11", null, jwt(101L)).body());
        assertEquals(300000L, novAfterArchive.get("categoryBudgets").get(1).get("spentAmount").asLong());
        assertTrue(novAfterArchive.get("categoryBudgets").get(1).get("categoryArchived").asBoolean());

        // Year boundary & leap year summaries (transaction_date, not created_at)
        assertEquals(511000L, json.readTree(send("GET", "/api/v1/finance/budgets/summary?month=2026-12", null, jwt(101L)).body())
                .get("totalExpense").asLong());
        assertEquals(222000L, json.readTree(send("GET", "/api/v1/finance/budgets/summary?month=2027-01", null, jwt(101L)).body())
                .get("totalExpense").asLong());
        assertEquals(333000L, json.readTree(send("GET", "/api/v1/finance/budgets/summary?month=2024-02", null, jwt(101L)).body())
                .get("totalExpense").asLong());
        assertEquals(0L, json.readTree(send("GET", "/api/v1/finance/budgets/summary?month=2025-02", null, jwt(101L)).body())
                .get("totalExpense").asLong());

        // 31. Fractional amount in an active category -> that category & overall become UNAVAILABLE_FRACTIONAL_AMOUNT while cat 10 stays AVAILABLE
        long catFracId = json.readTree(send("POST", "/api/v1/finance/categories",
                "{\"type\":\"EXPENSE\",\"name\":\"QA frac expense\"}", jwt(101L)).body()).get("categoryId").asLong();
        assertEquals(201, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-11\",\"categoryId\":" + catFracId + ",\"limitAmount\":50000}", jwt(101L)).statusCode());
        createTransaction(101L, "EXPENSE", "Fractional", "100.50", "2026-11-22T14:00:00", catFracId);
        var fracSummary = json.readTree(send("GET", "/api/v1/finance/budgets/summary?month=2026-11", null, jwt(101L)).body());
        assertEquals("UNAVAILABLE_FRACTIONAL_AMOUNT", fracSummary.get("overallSpendingStatus").asText());
        assertTrue(fracSummary.get("totalExpense").isNull());
        assertEquals("UNAVAILABLE_FRACTIONAL_AMOUNT", fracSummary.get("overallBudget").get("calculationStatus").asText());
        assertTrue(fracSummary.get("overallBudget").get("spentAmount").isNull());
        assertEquals("AVAILABLE", fracSummary.get("categoryBudgets").get(0).get("calculationStatus").asText());
        assertEquals(500000L, fracSummary.get("categoryBudgets").get(0).get("spentAmount").asLong());
        assertEquals("AVAILABLE", fracSummary.get("categoryBudgets").get(1).get("calculationStatus").asText());
        assertEquals(300000L, fracSummary.get("categoryBudgets").get(1).get("spentAmount").asLong());
        assertEquals("UNAVAILABLE_FRACTIONAL_AMOUNT", fracSummary.get("categoryBudgets").get(2).get("calculationStatus").asText());
        assertTrue(fracSummary.get("categoryBudgets").get(2).get("spentAmount").isNull());

        // 34-35. Transactions count & wallet balances remain completely untouched by budget operations
        assertEquals(txCountBefore + 1, jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class));
        assertEquals(bal1Before, json.readTree(send("GET", "/api/v1/finance/wallets/" + w1 + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());
        assertEquals(bal2Before, json.readTree(send("GET", "/api/v1/finance/wallets/" + w2 + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());
        assertTrue(SERVER_ERRORS.isEmpty(), "Unexpected server errors: " + SERVER_ERRORS);
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void concurrentDuplicateCreationsCrossUserReadsRollbackAndMigrationUpDownUpVerified() throws Exception {
        // 15. Concurrent duplicate overall budget creations (8 threads for user 101 -> 1x 201, 7x 409)
        var executor = Executors.newFixedThreadPool(8);
        try {
            var ready = new CountDownLatch(8);
            var start = new CountDownLatch(1);
            var futures = new ArrayList<Future<Integer>>(8);
            for (int i = 0; i < 8; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/budgets",
                            "{\"month\":\"2026-11\",\"limitAmount\":3000000}", jwt(101L)).statusCode();
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            int createdCount = 0;
            int conflictCount = 0;
            for (var f : futures) {
                int code = f.get(20, TimeUnit.SECONDS);
                if (code == 201) createdCount++;
                else if (code == 409) conflictCount++;
                else fail("Unexpected concurrent status: " + code);
            }
            assertEquals(1, createdCount);
            assertEquals(7, conflictCount);
            assertEquals(1L, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM monthly_budgets WHERE user_id = 101 AND budget_month = '2026-11' AND category_id IS NULL",
                    Long.class));

            // 37. Cross-user concurrent creations + summary reads under REPEATABLE READ -> zero gap-lock deadlocks
            createTransaction(101L, "EXPENSE", "Conc 101", "100000.00", "2026-10-10T10:00:00", 10L);
            createTransaction(202L, "EXPENSE", "Conc 202", "200000.00", "2026-10-10T10:00:00", 12L);
            var ready2 = new CountDownLatch(4);
            var start2 = new CountDownLatch(1);
            var f101 = executor.submit(() -> {
                ready2.countDown();
                assertTrue(start2.await(5, TimeUnit.SECONDS));
                return send("POST", "/api/v1/finance/budgets",
                        "{\"month\":\"2026-10\",\"categoryId\":10,\"limitAmount\":500000}", jwt(101L)).statusCode();
            });
            var f202 = executor.submit(() -> {
                ready2.countDown();
                assertTrue(start2.await(5, TimeUnit.SECONDS));
                return send("POST", "/api/v1/finance/budgets",
                        "{\"month\":\"2026-10\",\"categoryId\":12,\"limitAmount\":800000}", jwt(202L)).statusCode();
            });
            var r101 = executor.submit(() -> {
                ready2.countDown();
                assertTrue(start2.await(5, TimeUnit.SECONDS));
                for (int i = 0; i < 10; i++) {
                    var res = send("GET", "/api/v1/finance/budgets/summary?month=2026-10", null, jwt(101L));
                    assertEquals(200, res.statusCode());
                    assertEquals(100000L, json.readTree(res.body()).get("totalExpense").asLong());
                }
                return true;
            });
            var r202 = executor.submit(() -> {
                ready2.countDown();
                assertTrue(start2.await(5, TimeUnit.SECONDS));
                for (int i = 0; i < 10; i++) {
                    var res = send("GET", "/api/v1/finance/budgets/summary?month=2026-10", null, jwt(202L));
                    assertEquals(200, res.statusCode());
                    assertEquals(200000L, json.readTree(res.body()).get("totalExpense").asLong());
                }
                return true;
            });
            assertTrue(ready2.await(5, TimeUnit.SECONDS));
            start2.countDown();
            assertEquals(201, f101.get(20, TimeUnit.SECONDS));
            assertEquals(201, f202.get(20, TimeUnit.SECONDS));
            assertTrue(r101.get(20, TimeUnit.SECONDS));
            assertTrue(r202.get(20, TimeUnit.SECONDS));
            assertTrue(SERVER_ERRORS.isEmpty(), "Unexpected server errors: " + SERVER_ERRORS);
        } finally {
            executor.shutdownNow();
        }

        // 36. Rollback verification via temporary BEFORE INSERT trigger -> zero partial writes, sanitized 500, no stale locks
        long countBeforeFail = jdbc.queryForObject("SELECT COUNT(*) FROM monthly_budgets", Long.class);
        jdbc.execute("""
                CREATE TRIGGER trg_qa_fail_budget_insert
                BEFORE INSERT ON monthly_budgets
                FOR EACH ROW
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'QA simulated budget failure'
                """);
        try {
            var failRes = send("POST", "/api/v1/finance/budgets",
                    "{\"month\":\"2026-09\",\"limitAmount\":500000}", jwt(101L));
            assertEquals(500, failRes.statusCode());
            assertFalse(failRes.body().contains("QA simulated"));
            assertFalse(failRes.body().contains("SQLSTATE"));
            assertEquals(countBeforeFail, jdbc.queryForObject("SELECT COUNT(*) FROM monthly_budgets", Long.class));
        } finally {
            jdbc.update("DROP TRIGGER IF EXISTS trg_qa_fail_budget_insert");
            SERVER_ERRORS.clear();
        }
        // Subsequent insert succeeds cleanly (no stale locks left behind)
        assertEquals(201, send("POST", "/api/v1/finance/budgets",
                "{\"month\":\"2026-09\",\"limitAmount\":500000}", jwt(101L)).statusCode());

        // 38-41. Regression sanity checks on existing APIs with budgets migration applied
        assertEquals(200, send("GET", "/api/v1/finance/categories", null, jwt(101L)).statusCode());
        assertEquals(200, send("GET", "/api/transactions", null, jwt(101L)).statusCode());
        assertEquals(200, send("GET", "/api/v1/finance/wallets", null, jwt(101L)).statusCode());
        assertEquals(200, send("GET", "/api/v1/finance/wallets/balances", null, jwt(101L)).statusCode());
        assertEquals(200, send("GET", "/api/v1/finance/wallet-transfers", null, jwt(101L)).statusCode());

        // 43. Migration DOWN -> UP verification on disposable QA (preserving transactions & categories!)
        long catCount = jdbc.queryForObject("SELECT COUNT(*) FROM categories", Long.class);
        long txCount = jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class);
        executeCommentedSqlScript(dataSource, BUDGETS_DOWN);
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = ? AND TABLE_NAME = 'monthly_budgets'
                """, Integer.class, QA_DATABASE));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = ? AND TABLE_NAME = 'categories' AND COLUMN_NAME = 'owner_scope_id'
                """, Integer.class, QA_DATABASE));
        assertEquals(catCount, jdbc.queryForObject("SELECT COUNT(*) FROM categories", Long.class));
        assertEquals(txCount, jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class));

        executeRawSqlStatements(dataSource, Files.readString(BUDGETS_PREFLIGHT));
        executeCommentedSqlScript(dataSource, BUDGETS_UP);
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = ? AND TABLE_NAME = 'monthly_budgets'
                """, Integer.class, QA_DATABASE));
    }
}
