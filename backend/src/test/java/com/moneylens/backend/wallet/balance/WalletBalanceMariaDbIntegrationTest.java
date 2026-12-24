package com.moneylens.backend.wallet.balance;

import com.moneylens.backend.qa.QaMariaDbSupport;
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
import java.util.List;
import java.util.UUID;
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
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Isolated MariaDB 10.4.32 HTTP + InnoDB MVCC QA integration suite for Read-Only Wallet Balance Calculation (MVP-05D3A).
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
@Import(WalletBalanceMariaDbIntegrationTest.QaDataSourceConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WalletBalanceMariaDbIntegrationTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    static final Path WALLET_UP = Path.of("docs/migrations/wallets/wallets.up.sql.proposed");
    static final Path ASSIGNMENT_UP = Path.of(
            "docs/migrations/transaction-wallet-assignments/transaction-wallet-assignments.up.sql.proposed");
    static final Path TRANSFERS_UP = Path.of("docs/migrations/wallet-transfers/wallet-transfers.up.sql.proposed");

    @Container
    static final MariaDBContainer DATABASE = new MariaDBContainer(QaMariaDbSupport.IMAGE)
            .withCommand("--sql-mode=" + QaMariaDbSupport.SQL_MODE)
            .withDatabaseName(QA_DATABASE)
            .withUsername("qa_user")
            .withPassword(UUID.randomUUID().toString())
            .withReuse(false);

    @TestConfiguration(proxyBeanMethods = false)
    static class QaDataSourceConfiguration {
        @Bean
        DataSource dataSource() {
            return new AbstractDataSource() {
                @Override
                public Connection getConnection() throws SQLException {
                    return QaMariaDbSupport.connect(DATABASE, QA_DATABASE);
                }

                @Override
                public Connection getConnection(String username, String password) throws SQLException {
                    throw new SQLException("QA datasource credential overrides are forbidden");
                }
            };
        }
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
    static void initialize(@Autowired DataSource source, @Autowired WalletBalanceService service) throws Exception {
        try (var connection = source.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertNotEquals("moneylens_db", connection.getCatalog());
            assertNotEquals(3306, DATABASE.getMappedPort(3306));
        }
        assertTrue(AopUtils.isAopProxy(service), "Transactional advice must be active on WalletBalanceService");
        new ResourceDatabasePopulator(new ClassPathResource("qa/mariadb-schema.sql")).execute(source);
        try (var connection = source.getConnection()) {
            QaMariaDbSupport.applyTransactionItemsMigration(connection);
        }
        executeCommentedSqlScript(source, WALLET_UP);
        executeCommentedSqlScript(source, ASSIGNMENT_UP);
        executeCommentedSqlScript(source, TRANSFERS_UP);
    }

    @BeforeEach
    void resetQaFixture() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertTrue(DATABASE.isRunning());
        }
        jdbc.update("DELETE FROM wallet_transfers");
        jdbc.update("DELETE FROM transaction_wallet_assignments");
        jdbc.update("DELETE FROM transactions");
        jdbc.update("DELETE FROM wallets");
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
        String sqlBlock = raw.substring(start + 2, end).trim();
        try (var connection = source.getConnection();
             var statement = connection.createStatement()) {
            for (String stmt : sqlBlock.split(";")) {
                String trimmed = stmt.strip();
                if (!trimmed.isEmpty()) {
                    statement.execute(trimmed);
                }
            }
        }
    }

    private String jwt(long userId) {
        Instant now = Instant.now();
        return encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(),
                JwtClaimsSet.builder()
                        .issuer("moneylens-qa")
                        .subject(Long.toString(userId))
                        .issuedAt(now.minusSeconds(60))
                        .expiresAt(now.plusSeconds(600))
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

    private long createWallet(long userId, String name, String kind, long openingBalance) throws Exception {
        var res = send("POST", "/api/v1/finance/wallets",
                String.format("{\"name\":\"%s\",\"kind\":\"%s\",\"openingBalance\":%d}", name, kind, openingBalance),
                jwt(userId));
        assertEquals(201, res.statusCode());
        return json.readTree(res.body()).get("walletId").asLong();
    }

    private long createTransaction(long userId, String type, String title, String amount, Long categoryId) throws Exception {
        var res = send("POST", "/api/transactions",
                String.format(
                        "{\"transactionType\":\"%s\",\"title\":\"%s\",\"amount\":%s,\"transactionDate\":\"2026-11-28T10:00:00\",\"categoryId\":%s}",
                        type, title, amount, categoryId == null ? "null" : categoryId.toString()),
                jwt(userId));
        assertEquals(201, res.statusCode());
        return json.readTree(res.body()).get("transactionId").asLong();
    }

    private void assign(long userId, long txId, long walletId) throws Exception {
        assertEquals(200, send("PUT", "/api/v1/finance/transactions/" + txId + "/wallet",
                "{\"walletId\":" + walletId + "}", jwt(userId)).statusCode());
    }

    @Test
    void jwtSecurityAndEmptyWalletListAndOpeningBalanceOnlyVerified() throws Exception {
        assertEquals(401, send("GET", "/api/v1/finance/wallets/balances", null, null).statusCode());
        assertEquals(401, send("GET", "/api/v1/finance/wallets/1/balance", null, "invalid-jwt").statusCode());

        var emptyRes = send("GET", "/api/v1/finance/wallets/balances", null, jwt(101L));
        assertEquals(200, emptyRes.statusCode());
        JsonNode empty = json.readTree(emptyRes.body());
        assertEquals(0, empty.get("walletCount").asInt());
        assertEquals(0L, empty.get("totalOpeningBalance").asLong());
        assertEquals(0L, empty.get("totalCurrentBalance").asLong());
        assertEquals("AVAILABLE", empty.get("calculationStatus").asText());
        assertTrue(empty.get("wallets").isEmpty());

        long wEmpty = createWallet(101L, "Empty Wallet", "CASH", 0L);
        long wOpening = createWallet(101L, "Opening Only", "BANK", 750000L);

        var r1 = json.readTree(send("GET", "/api/v1/finance/wallets/" + wEmpty + "/balance", null, jwt(101L)).body());
        assertEquals(0L, r1.get("currentBalance").asLong());
        assertEquals(0L, r1.get("assignedTransactionCount").asLong());
        assertEquals("AVAILABLE", r1.get("calculationStatus").asText());

        var r2 = json.readTree(send("GET", "/api/v1/finance/wallets/" + wOpening + "/balance", null, jwt(101L)).body());
        assertEquals(750000L, r2.get("openingBalance").asLong());
        assertEquals(750000L, r2.get("currentBalance").asLong());

        // Read-only GET must not create transactions, assignments, transfers table, or current_balance column
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM transaction_wallet_assignments", Long.class));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'transfers'
                """, Integer.class));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wallets' AND COLUMN_NAME = 'current_balance'
                """, Integer.class));
    }

    @Test
    void fullCalculationRulesMutationsArchiveNegativeAndCrossUserIsolationVerified() throws Exception {
        long w1 = createWallet(101L, "Main Cash", "CASH", 500000L);
        long w2 = createWallet(101L, "Bank Reserve", "BANK", 200000L);
        long w202 = createWallet(202L, "User 202 Secret", "EWALLET", 900000L);

        long txIncManual = createTransaction(101L, "INCOME", "Salary", "1000000.00", 14L);
        long txExpManual = createTransaction(101L, "EXPENSE", "Lunch", "150000.00", 11L);
        long txUnassigned = createTransaction(101L, "EXPENSE", "Unassigned", "99999.00", 11L);
        long txOtherWallet = createTransaction(101L, "EXPENSE", "On Bank", "50000.00", 11L);
        long txToDelete = createTransaction(101L, "EXPENSE", "Deleted Soon", "30000.00", 11L);
        long txOtherUser = createTransaction(202L, "INCOME", "User 202 Income", "400000.00", null);

        // Include non-MANUAL source_type (e.g. RECEIPT_SCAN) assigned to w1
        jdbc.update("""
                INSERT INTO transactions (user_id, category_id, transaction_type, title, amount, transaction_date, source_type)
                VALUES (101, 11, 'EXPENSE', 'Scanned Receipt', 25000.00, '2026-11-28 10:30:00', 'RECEIPT_SCAN')
                """);
        long txScanned = jdbc.queryForObject(
                "SELECT transaction_id FROM transactions WHERE user_id = 101 AND source_type = 'RECEIPT_SCAN'",
                Long.class);

        assign(101L, txIncManual, w1);
        assign(101L, txExpManual, w1);
        assign(101L, txScanned, w1);
        assign(101L, txToDelete, w1);
        assign(101L, txOtherWallet, w2);
        assign(202L, txOtherUser, w202);

        // Soft delete txToDelete -> excluded immediately
        assertEquals(204, send("DELETE", "/api/transactions/" + txToDelete, null, jwt(101L)).statusCode());

        // w1 = 500000 + 1000000 - (150000 + 25000) = 1325000; w2 = 200000 - 50000 = 150000; total = 1475000
        var b1 = json.readTree(send("GET", "/api/v1/finance/wallets/" + w1 + "/balance", null, jwt(101L)).body());
        assertEquals(1000000L, b1.get("totalAssignedIncome").asLong());
        assertEquals(175000L, b1.get("totalAssignedExpense").asLong());
        assertEquals(1325000L, b1.get("currentBalance").asLong());
        assertEquals(3L, b1.get("assignedTransactionCount").asLong());

        // Category update does NOT affect wallet balance
        assertEquals(200, send("PUT", "/api/v1/finance/categories/11",
                "{\"type\":\"EXPENSE\",\"name\":\"QA own expense\",\"iconKey\":\"food\",\"colorHex\":\"#E3F1FF\"}",
                jwt(101L)).statusCode());
        assertEquals(1325000L, json.readTree(
                send("GET", "/api/v1/finance/wallets/" + w1 + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());

        // Reassign txExpManual (150000) from w1 to w2 -> w1 = 1475000, w2 = 0 (200000 - 50000 - 150000)
        assign(101L, txExpManual, w2);
        assertEquals(1475000L, json.readTree(
                send("GET", "/api/v1/finance/wallets/" + w1 + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());
        assertEquals(0L, json.readTree(
                send("GET", "/api/v1/finance/wallets/" + w2 + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());

        // Change txExpManual amount 150000 -> 250000 on w2 -> w2 becomes NEGATIVE (-100000, never clamped to 0!)
        assertEquals(200, send("PUT", "/api/transactions/" + txExpManual,
                "{\"transactionType\":\"EXPENSE\",\"title\":\"Large Expense\",\"amount\":250000.00,\"transactionDate\":\"2026-11-28T10:00:00\",\"categoryId\":11}",
                jwt(101L)).statusCode());
        assertEquals(-100000L, json.readTree(
                send("GET", "/api/v1/finance/wallets/" + w2 + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());

        // Change txExpManual from EXPENSE -> INCOME -> w2 = 200000 - 50000 + 250000 = 400000
        assertEquals(200, send("PUT", "/api/transactions/" + txExpManual,
                "{\"transactionType\":\"INCOME\",\"title\":\"Refund\",\"amount\":250000.00,\"transactionDate\":\"2026-11-28T10:00:00\",\"categoryId\":14}",
                jwt(101L)).statusCode());
        assertEquals(400000L, json.readTree(
                send("GET", "/api/v1/finance/wallets/" + w2 + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());

        // Unassign txExpManual from w2 -> w2 returns to 150000
        assertEquals(204, send("DELETE", "/api/v1/finance/transactions/" + txExpManual + "/wallet", null, jwt(101L)).statusCode());
        assertEquals(150000L, json.readTree(
                send("GET", "/api/v1/finance/wallets/" + w2 + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());

        // Update w2 opening balance 200000 -> 300000 -> currentBalance updates to 250000
        assertEquals(200, send("PUT", "/api/v1/finance/wallets/" + w2,
                "{\"name\":\"Bank Reserve\",\"kind\":\"BANK\",\"openingBalance\":300000}", jwt(101L)).statusCode());
        assertEquals(250000L, json.readTree(
                send("GET", "/api/v1/finance/wallets/" + w2 + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());

        // Archive w2 -> historical balance preserved via /{id}/balance and /balances?includeArchived=true, excluded from includeArchived=false
        assertEquals(200, send("PATCH", "/api/v1/finance/wallets/" + w2 + "/archive", "{\"archived\":true}", jwt(101L)).statusCode());
        var w2Hist = json.readTree(send("GET", "/api/v1/finance/wallets/" + w2 + "/balance", null, jwt(101L)).body());
        assertTrue(w2Hist.get("archived").asBoolean());
        assertEquals(250000L, w2Hist.get("currentBalance").asLong());

        var allWallets = json.readTree(send("GET", "/api/v1/finance/wallets/balances?includeArchived=true", null, jwt(101L)).body());
        assertEquals(2, allWallets.get("walletCount").asInt());
        assertEquals(1725000L, allWallets.get("totalCurrentBalance").asLong());

        var activeOnly = json.readTree(send("GET", "/api/v1/finance/wallets/balances?includeArchived=false", null, jwt(101L)).body());
        assertEquals(1, activeOnly.get("walletCount").asInt());
        assertEquals(1475000L, activeOnly.get("totalCurrentBalance").asLong());

        // User 101 cannot inspect User 202 wallet; User 202 balance ignores User 101 data
        var crossGet = send("GET", "/api/v1/finance/wallets/" + w202 + "/balance", null, jwt(101L));
        assertEquals(404, crossGet.statusCode());
        assertFalse(crossGet.body().contains("User 202"));
        var b202 = json.readTree(send("GET", "/api/v1/finance/wallets/" + w202 + "/balance", null, jwt(202L)).body());
        assertEquals(1300000L, b202.get("currentBalance").asLong());

        // Verify unassigned transaction id did not change anything
        assertTrue(txUnassigned > 0);
    }

    @Test
    void fractionalVndCompatibilityAndMaxSupportedValuesHandledSafely() throws Exception {
        long wMax = createWallet(101L, "Max VND", "BANK", 999_999_999_999_999L);
        long wFrac = createWallet(101L, "Fractional", "CASH", 100000L);
        long wTwoHalves = createWallet(101L, "Two Halves", "EWALLET", 50000L);

        long txMax = createTransaction(101L, "INCOME", "Max Tx", "9999999999999.00", 14L);
        assign(101L, txMax, wMax);

        var maxRes = json.readTree(send("GET", "/api/v1/finance/wallets/" + wMax + "/balance", null, jwt(101L)).body());
        assertEquals("AVAILABLE", maxRes.get("calculationStatus").asText());
        assertEquals(1_009_999_999_999_998L, maxRes.get("currentBalance").asLong());

        // Fractional amount 12500.50 -> UNAVAILABLE_FRACTIONAL_AMOUNT, currentBalance = null (never silently rounded!)
        long txFrac = createTransaction(101L, "EXPENSE", "Frac Coffee", "12500.50", 11L);
        assign(101L, txFrac, wFrac);

        var fracRes = json.readTree(send("GET", "/api/v1/finance/wallets/" + wFrac + "/balance", null, jwt(101L)).body());
        assertEquals("UNAVAILABLE_FRACTIONAL_AMOUNT", fracRes.get("calculationStatus").asText());
        assertTrue(fracRes.get("currentBalance").isNull());
        assertTrue(fracRes.get("totalAssignedIncome").isNull());
        assertTrue(fracRes.get("totalAssignedExpense").isNull());
        assertEquals(100000L, fracRes.get("openingBalance").asLong());

        // Two 100.50 expenses sum to 201.00, yet per-row TRUNCATE check still detects fractional VND!
        long txHalf1 = createTransaction(101L, "EXPENSE", "Half 1", "100.50", 11L);
        long txHalf2 = createTransaction(101L, "EXPENSE", "Half 2", "100.50", 11L);
        assign(101L, txHalf1, wTwoHalves);
        assign(101L, txHalf2, wTwoHalves);
        var halvesRes = json.readTree(send("GET", "/api/v1/finance/wallets/" + wTwoHalves + "/balance", null, jwt(101L)).body());
        assertEquals("UNAVAILABLE_FRACTIONAL_AMOUNT", halvesRes.get("calculationStatus").asText());
        assertTrue(halvesRes.get("currentBalance").isNull());

        // Stored transaction amounts remain completely unmodified
        assertEquals(0, new BigDecimal("12500.50").compareTo(jdbc.queryForObject(
                "SELECT amount FROM transactions WHERE transaction_id = ?", BigDecimal.class, txFrac)));

        // Aggregate /balances keeps healthy wMax exact while reporting aggregate totalCurrentBalance = null
        var summary = json.readTree(send("GET", "/api/v1/finance/wallets/balances", null, jwt(101L)).body());
        assertEquals(3, summary.get("walletCount").asInt());
        assertEquals(2, summary.get("unavailableWalletCount").asInt());
        assertEquals("UNAVAILABLE_FRACTIONAL_AMOUNT", summary.get("calculationStatus").asText());
        assertTrue(summary.get("totalCurrentBalance").isNull());
        assertEquals(1_000_000_000_149_999L, summary.get("totalOpeningBalance").asLong());
    }

    @Test
    void concurrentReassignmentsAndMutationsPreserveConsistentBalanceSnapshotAndExistingApis() throws Exception {
        long wA = createWallet(101L, "Wallet A", "CASH", 300000L);
        long wB = createWallet(101L, "Wallet B", "BANK", 500000L);
        long txMove = createTransaction(101L, "EXPENSE", "Moving Tx", "100000.00", 11L);
        assign(101L, txMove, wA);
        // Expected constant aggregate total while moving txMove between wA and wB: 300000 + 500000 - 100000 = 700000

        var executor = Executors.newFixedThreadPool(4);
        try {
            var start = new CountDownLatch(1);
            var writer = executor.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                for (int i = 0; i < 15; i++) {
                    long target = (i % 2 == 0) ? wB : wA;
                    assertEquals(200, send("PUT", "/api/v1/finance/transactions/" + txMove + "/wallet",
                            "{\"walletId\":" + target + "}", jwt(101L)).statusCode());
                }
                return true;
            });
            var reader1 = executor.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                for (int i = 0; i < 20; i++) {
                    var res = send("GET", "/api/v1/finance/wallets/balances", null, jwt(101L));
                    assertEquals(200, res.statusCode());
                    JsonNode body = json.readTree(res.body());
                    assertEquals("AVAILABLE", body.get("calculationStatus").asText());
                    // Atomic MVCC snapshot: aggregate total MUST ALWAYS be 700000 (never 800000 or 600000!)
                    assertEquals(700000L, body.get("totalCurrentBalance").asLong());
                }
                return true;
            });
            var reader2 = executor.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                for (int i = 0; i < 20; i++) {
                    var res = send("GET", "/api/v1/finance/wallets/balances", null, jwt(101L));
                    assertEquals(200, res.statusCode());
                    JsonNode body = json.readTree(res.body());
                    assertEquals(700000L, body.get("totalCurrentBalance").asLong());
                }
                return true;
            });

            start.countDown();
            assertTrue(writer.get(30, TimeUnit.SECONDS));
            assertTrue(reader1.get(30, TimeUnit.SECONDS));
            assertTrue(reader2.get(30, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }

        // Regressions: existing Wallet CRUD, Category, Assignment, and Transaction endpoints remain intact
        var walletCrud = send("GET", "/api/v1/finance/wallets/" + wA, null, jwt(101L));
        assertEquals(200, walletCrud.statusCode());
        assertFalse(json.readTree(walletCrud.body()).has("currentBalance"));
        assertEquals(200, send("GET", "/api/v1/finance/categories", null, jwt(101L)).statusCode());
        assertEquals(200, send("GET", "/api/v1/finance/transactions/" + txMove + "/wallet", null, jwt(101L)).statusCode());
        assertEquals(200, send("GET", "/api/transactions", null, jwt(101L)).statusCode());
    }

    @Test
    void transfersReflectInWalletBalancesWithoutJoinMultiplicationOrChangingTransactions() throws Exception {
        long wA = createWallet(101L, "Transfer Cash", "CASH", 500000L);
        long wB = createWallet(101L, "Transfer Bank", "BANK", 200000L);

        long txInc = createTransaction(101L, "INCOME", "Bonus", "100000.00", 14L);
        long txExpA = createTransaction(101L, "EXPENSE", "Snack", "40000.00", 11L);
        long txExpB = createTransaction(101L, "EXPENSE", "Fee", "20000.00", 11L);
        assign(101L, txInc, wA);
        assign(101L, txExpA, wA);
        assign(101L, txExpB, wB);

        // Before transfers: wA = 560000, wB = 180000, total = 740000
        long txCountBefore = jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class);

        // Execute 3 transfers (multiple transactions + multiple transfers must NEVER multiply sums!)
        assertEquals(201, send("POST", "/api/v1/finance/wallet-transfers",
                "{\"fromWalletId\":" + wA + ",\"toWalletId\":" + wB + ",\"amount\":150000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                jwt(101L)).statusCode());
        assertEquals(201, send("POST", "/api/v1/finance/wallet-transfers",
                "{\"fromWalletId\":" + wA + ",\"toWalletId\":" + wB + ",\"amount\":50000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                jwt(101L)).statusCode());
        assertEquals(201, send("POST", "/api/v1/finance/wallet-transfers",
                "{\"fromWalletId\":" + wB + ",\"toWalletId\":" + wA + ",\"amount\":30000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                jwt(101L)).statusCode());

        assertEquals(txCountBefore, jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class));

        var balA = json.readTree(send("GET", "/api/v1/finance/wallets/" + wA + "/balance", null, jwt(101L)).body());
        assertEquals(100000L, balA.get("totalAssignedIncome").asLong());
        assertEquals(40000L, balA.get("totalAssignedExpense").asLong());
        assertEquals(30000L, balA.get("totalIncomingTransfers").asLong());
        assertEquals(200000L, balA.get("totalOutgoingTransfers").asLong());
        assertEquals(390000L, balA.get("currentBalance").asLong());

        var balB = json.readTree(send("GET", "/api/v1/finance/wallets/" + wB + "/balance", null, jwt(101L)).body());
        assertEquals(0L, balB.get("totalAssignedIncome").asLong());
        assertEquals(20000L, balB.get("totalAssignedExpense").asLong());
        assertEquals(200000L, balB.get("totalIncomingTransfers").asLong());
        assertEquals(30000L, balB.get("totalOutgoingTransfers").asLong());
        assertEquals(350000L, balB.get("currentBalance").asLong());

        var summary = json.readTree(send("GET", "/api/v1/finance/wallets/balances", null, jwt(101L)).body());
        assertEquals(100000L, summary.get("totalAssignedIncome").asLong());
        assertEquals(60000L, summary.get("totalAssignedExpense").asLong());
        assertEquals(740000L, summary.get("totalCurrentBalance").asLong());

        // Archive wB -> historical balance & transfer totals preserved
        assertEquals(200, send("PATCH", "/api/v1/finance/wallets/" + wB + "/archive", "{\"archived\":true}", jwt(101L)).statusCode());
        var archivedB = json.readTree(send("GET", "/api/v1/finance/wallets/" + wB + "/balance", null, jwt(101L)).body());
        assertTrue(archivedB.get("archived").asBoolean());
        assertEquals(350000L, archivedB.get("currentBalance").asLong());
        assertEquals(200000L, archivedB.get("totalIncomingTransfers").asLong());
        assertEquals(30000L, archivedB.get("totalOutgoingTransfers").asLong());
    }
}
