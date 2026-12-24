package com.moneylens.backend.wallet.assignment;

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
import java.util.concurrent.atomic.AtomicBoolean;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

/**
 * Isolated MariaDB 10.4.32 HTTP + InnoDB + Composite-FK QA integration suite for Transaction-to-Wallet Associations.
 * Opt-in only (-Dmoneylens.mariadb.qa=true). Never touches port 3306 or moneylens_db.
 */
@EnabledIfSystemProperty(named = "moneylens.mariadb.qa", matches = "true")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-qa",
        "spring.sql.init.mode=never",
        "server.error.include-message=never",
        "server.error.include-stacktrace=never"
})
@Import(TransactionWalletMariaDbIntegrationTest.QaDataSourceConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TransactionWalletMariaDbIntegrationTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    static final Path WALLET_UP = Path.of("docs/migrations/wallets/wallets.up.sql.proposed");
    static final Path ASSIGNMENT_UP = Path.of(
            "docs/migrations/transaction-wallet-assignments/transaction-wallet-assignments.up.sql.proposed");
    static final Path ASSIGNMENT_DOWN = Path.of(
            "docs/migrations/transaction-wallet-assignments/transaction-wallet-assignments.down.sql.proposed");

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
    @MockitoSpyBean private TransactionWalletRepository repository;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @BeforeAll
    static void initialize(@Autowired DataSource source, @Autowired TransactionWalletService service) throws Exception {
        try (var connection = source.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertNotEquals("moneylens_db", connection.getCatalog());
            assertNotEquals(3306, DATABASE.getMappedPort(3306));
        }
        assertTrue(AopUtils.isAopProxy(service), "Transactional advice must be active on TransactionWalletService");
        new ResourceDatabasePopulator(new ClassPathResource("qa/mariadb-schema.sql")).execute(source);
        executeCommentedSqlScript(source, WALLET_UP);
        executeCommentedSqlScript(source, ASSIGNMENT_UP);
    }

    @BeforeEach
    void resetQaFixture() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertTrue(DATABASE.isRunning());
        }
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
                JwsHeader.with(MacAlgorithm.HS256).build(),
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

    private long createTransaction(long userId, String title, String amount, long categoryId) throws Exception {
        var res = send("POST", "/api/transactions",
                String.format(
                        "{\"transactionType\":\"EXPENSE\",\"title\":\"%s\",\"amount\":%s,\"transactionDate\":\"2026-11-28T10:00:00\",\"categoryId\":%d}",
                        title, amount, categoryId),
                jwt(userId));
        assertEquals(201, res.statusCode());
        return json.readTree(res.body()).get("transactionId").asLong();
    }

    @Test
    void jwtRequiredAndInvalidTokensRejected() throws Exception {
        assertEquals(401, send("GET", "/api/v1/finance/transactions/1/wallet", null, null).statusCode());
        assertEquals(401, send("PUT", "/api/v1/finance/transactions/1/wallet", "{\"walletId\":1}", "bad-jwt").statusCode());
        assertEquals(401, send("DELETE", "/api/v1/finance/transactions/1/wallet", null, null).statusCode());
    }

    @Test
    void assignRepeatReassignUnassignAndNoMutationToTransactionOrWalletBalance() throws Exception {
        long w1 = createWallet(101L, "Tiền mặt", "CASH", 500000L);
        long w2 = createWallet(101L, "Vietcombank", "BANK", 2000000L);
        long txId = createTransaction(101L, "Ăn trưa", "75000.00", 11L);

        // 1. Unassigned transaction returns 200 with assigned=false
        var initial = send("GET", "/api/v1/finance/transactions/" + txId + "/wallet", null, jwt(101L));
        assertEquals(200, initial.statusCode());
        JsonNode initialJson = json.readTree(initial.body());
        assertFalse(initialJson.get("assigned").asBoolean());
        assertTrue(initialJson.get("walletId").isNull());

        // 2. Assign to w1
        var assigned1 = send("PUT", "/api/v1/finance/transactions/" + txId + "/wallet",
                "{\"walletId\":" + w1 + "}", jwt(101L));
        assertEquals(200, assigned1.statusCode());
        JsonNode a1 = json.readTree(assigned1.body());
        assertTrue(a1.get("assigned").asBoolean());
        assertEquals(w1, a1.get("walletId").asLong());
        assertEquals("Tiền mặt", a1.get("walletName").asText());
        assertFalse(a1.has("userId"));
        assertFalse(a1.has("currentBalance"));

        // 3. Repeated same assignment -> idempotent 200, still 1 row
        var repeat = send("PUT", "/api/v1/finance/transactions/" + txId + "/wallet",
                "{\"walletId\":" + w1 + "}", jwt(101L));
        assertEquals(200, repeat.statusCode());
        assertEquals(w1, json.readTree(repeat.body()).get("walletId").asLong());
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM transaction_wallet_assignments", Long.class));

        // 4. Reassign to w2 -> still 1 row, updated walletId
        var reassigned = send("PUT", "/api/v1/finance/transactions/" + txId + "/wallet",
                "{\"walletId\":" + w2 + "}", jwt(101L));
        assertEquals(200, reassigned.statusCode());
        assertEquals(w2, json.readTree(reassigned.body()).get("walletId").asLong());
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM transaction_wallet_assignments", Long.class));

        // 5. Unassign -> 204, transaction & wallets preserved, opening_balance untouched
        var deleted = send("DELETE", "/api/v1/finance/transactions/" + txId + "/wallet", null, jwt(101L));
        assertEquals(204, deleted.statusCode());
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM transaction_wallet_assignments", Long.class));

        // 6. Transaction fields unchanged and no new transactions or transfers created
        var txRow = jdbc.queryForMap(
                "SELECT amount, transaction_type, title, transaction_date FROM transactions WHERE transaction_id = ?", txId);
        assertEquals(0, new BigDecimal("75000.00").compareTo((BigDecimal) txRow.get("amount")));
        assertEquals("EXPENSE", txRow.get("transaction_type"));
        assertEquals("Ăn trưa", txRow.get("title"));
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class));
        assertEquals(500000L, jdbc.queryForObject("SELECT opening_balance FROM wallets WHERE wallet_id = ?", Long.class, w1));
        assertEquals(2000000L, jdbc.queryForObject("SELECT opening_balance FROM wallets WHERE wallet_id = ?", Long.class, w2));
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
    void archivedWalletSoftDeletedMissingAndCrossUserRulesAndSqlCompositeFkEnforced() throws Exception {
        long w101Active = createWallet(101L, "Own Active", "CASH", 100000L);
        long w101Archived = createWallet(101L, "Own Archived", "BANK", 50000L);
        long w202 = createWallet(202L, "Other User Wallet", "EWALLET", 900000L);

        long tx101Historical = createTransaction(101L, "Historical", "15000.00", 11L);
        long tx101Other = createTransaction(101L, "Fresh", "25000.00", 11L);
        long tx101Deleted = createTransaction(101L, "To Delete", "30000.00", 11L);
        long tx202 = createTransaction(202L, "Other Tx", "40000.00", 12L);

        // Assign historical tx to w101Archived BEFORE archiving it
        assertEquals(200, send("PUT", "/api/v1/finance/transactions/" + tx101Historical + "/wallet",
                "{\"walletId\":" + w101Archived + "}", jwt(101L)).statusCode());
        assertEquals(200, send("PATCH", "/api/v1/finance/wallets/" + w101Archived + "/archive",
                "{\"archived\":true}", jwt(101L)).statusCode());

        // Historical assignment survives archive and same-wallet repeat stays allowed
        var histGet = send("GET", "/api/v1/finance/transactions/" + tx101Historical + "/wallet", null, jwt(101L));
        assertEquals(200, histGet.statusCode());
        JsonNode histNode = json.readTree(histGet.body());
        assertTrue(histNode.get("assigned").asBoolean());
        assertFalse(histNode.get("walletActive").asBoolean());
        assertTrue(histNode.get("walletArchived").asBoolean());
        assertEquals(200, send("PUT", "/api/v1/finance/transactions/" + tx101Historical + "/wallet",
                "{\"walletId\":" + w101Archived + "}", jwt(101L)).statusCode());

        // Assigning a different transaction to archived wallet -> 409 Conflict
        assertEquals(409, send("PUT", "/api/v1/finance/transactions/" + tx101Other + "/wallet",
                "{\"walletId\":" + w101Archived + "}", jwt(101L)).statusCode());

        // Soft-delete tx101Deleted after assigning it -> GET/PUT/DELETE return 404
        assertEquals(200, send("PUT", "/api/v1/finance/transactions/" + tx101Deleted + "/wallet",
                "{\"walletId\":" + w101Active + "}", jwt(101L)).statusCode());
        assertEquals(204, send("DELETE", "/api/transactions/" + tx101Deleted, null, jwt(101L)).statusCode());
        assertEquals(404, send("GET", "/api/v1/finance/transactions/" + tx101Deleted + "/wallet", null, jwt(101L)).statusCode());
        assertEquals(404, send("PUT", "/api/v1/finance/transactions/" + tx101Deleted + "/wallet",
                "{\"walletId\":" + w101Active + "}", jwt(101L)).statusCode());
        assertEquals(404, send("DELETE", "/api/v1/finance/transactions/" + tx101Deleted + "/wallet", null, jwt(101L)).statusCode());

        // Missing tx/wallet and cross-user tx/wallet -> 404 without data leakage
        assertEquals(404, send("GET", "/api/v1/finance/transactions/999999/wallet", null, jwt(101L)).statusCode());
        assertEquals(404, send("PUT", "/api/v1/finance/transactions/" + tx101Other + "/wallet",
                "{\"walletId\":999999}", jwt(101L)).statusCode());
        var crossWallet = send("PUT", "/api/v1/finance/transactions/" + tx101Other + "/wallet",
                "{\"walletId\":" + w202 + "}", jwt(101L));
        assertEquals(404, crossWallet.statusCode());
        assertFalse(crossWallet.body().contains("Other User Wallet"));
        assertEquals(404, send("PUT", "/api/v1/finance/transactions/" + tx202 + "/wallet",
                "{\"walletId\":" + w101Active + "}", jwt(101L)).statusCode());
        assertEquals(404, send("GET", "/api/v1/finance/transactions/" + tx202 + "/wallet", null, jwt(101L)).statusCode());
        assertEquals(404, send("DELETE", "/api/v1/finance/transactions/" + tx202 + "/wallet", null, jwt(101L)).statusCode());

        // Direct SQL cross-user assignment MUST be rejected by composite FKs fk_twa_tx / fk_twa_wallet!
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO transaction_wallet_assignments (transaction_id, wallet_id, user_id) VALUES (?, ?, ?)",
                tx101Other, w202, 101L));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO transaction_wallet_assignments (transaction_id, wallet_id, user_id) VALUES (?, ?, ?)",
                tx101Other, w202, 202L));
        // Direct SQL duplicate assignment for already assigned tx101Historical rejected by PK
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO transaction_wallet_assignments (transaction_id, wallet_id, user_id) VALUES (?, ?, ?)",
                tx101Historical, w101Active, 101L));
        // Physical DELETE of referenced wallet rejected by ON DELETE RESTRICT
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "DELETE FROM wallets WHERE wallet_id = ?", w101Archived));
    }

    @Test
    void concurrentAssignmentConflictsArchiveAndSoftDeleteRacesPreserveIntegrity() throws Exception {
        long w1 = createWallet(101L, "Race Cash", "CASH", 10000L);
        long w2 = createWallet(101L, "Race Bank", "BANK", 20000L);
        long tx1 = createTransaction(101L, "Race Assign", "10000.00", 11L);
        long tx2 = createTransaction(101L, "Race Archive", "20000.00", 11L);
        long tx3 = createTransaction(101L, "Race Delete", "30000.00", 11L);

        var executor = Executors.newFixedThreadPool(2);
        try {
            // 1. Concurrent conflicting assignments to w1 and w2
            var ready1 = new CountDownLatch(2);
            var start1 = new CountDownLatch(1);
            var f1 = executor.submit(() -> {
                ready1.countDown();
                assertTrue(start1.await(5, TimeUnit.SECONDS));
                return send("PUT", "/api/v1/finance/transactions/" + tx1 + "/wallet", "{\"walletId\":" + w1 + "}", jwt(101L)).statusCode();
            });
            var f2 = executor.submit(() -> {
                ready1.countDown();
                assertTrue(start1.await(5, TimeUnit.SECONDS));
                return send("PUT", "/api/v1/finance/transactions/" + tx1 + "/wallet", "{\"walletId\":" + w2 + "}", jwt(101L)).statusCode();
            });
            assertTrue(ready1.await(5, TimeUnit.SECONDS));
            start1.countDown();
            assertEquals(200, f1.get(15, TimeUnit.SECONDS));
            assertEquals(200, f2.get(15, TimeUnit.SECONDS));
            assertEquals(1L, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM transaction_wallet_assignments WHERE transaction_id = ?", Long.class, tx1));
            long winnerWallet = jdbc.queryForObject(
                    "SELECT wallet_id FROM transaction_wallet_assignments WHERE transaction_id = ?", Long.class, tx1);
            assertTrue(winnerWallet == w1 || winnerWallet == w2);

            // 2. Concurrent archive w2 vs assign tx2 -> w2
            var ready2 = new CountDownLatch(2);
            var start2 = new CountDownLatch(1);
            var archFuture = executor.submit(() -> {
                ready2.countDown();
                assertTrue(start2.await(5, TimeUnit.SECONDS));
                return send("PATCH", "/api/v1/finance/wallets/" + w2 + "/archive", "{\"archived\":true}", jwt(101L)).statusCode();
            });
            var assignArchFuture = executor.submit(() -> {
                ready2.countDown();
                assertTrue(start2.await(5, TimeUnit.SECONDS));
                return send("PUT", "/api/v1/finance/transactions/" + tx2 + "/wallet", "{\"walletId\":" + w2 + "}", jwt(101L)).statusCode();
            });
            assertTrue(ready2.await(5, TimeUnit.SECONDS));
            start2.countDown();
            assertEquals(200, archFuture.get(15, TimeUnit.SECONDS));
            int assignArchStatus = assignArchFuture.get(15, TimeUnit.SECONDS);
            assertTrue(assignArchStatus == 200 || assignArchStatus == 409);
            if (assignArchStatus == 409) {
                assertEquals(0L, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM transaction_wallet_assignments WHERE transaction_id = ?", Long.class, tx2));
            } else {
                assertEquals(1L, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM transaction_wallet_assignments WHERE transaction_id = ?", Long.class, tx2));
            }

            // 3. Concurrent soft-delete tx3 vs assign tx3 -> w1
            var ready3 = new CountDownLatch(2);
            var start3 = new CountDownLatch(1);
            var delFuture = executor.submit(() -> {
                ready3.countDown();
                assertTrue(start3.await(5, TimeUnit.SECONDS));
                return send("DELETE", "/api/transactions/" + tx3, null, jwt(101L)).statusCode();
            });
            var assignDelFuture = executor.submit(() -> {
                ready3.countDown();
                assertTrue(start3.await(5, TimeUnit.SECONDS));
                return send("PUT", "/api/v1/finance/transactions/" + tx3 + "/wallet", "{\"walletId\":" + w1 + "}", jwt(101L)).statusCode();
            });
            assertTrue(ready3.await(5, TimeUnit.SECONDS));
            start3.countDown();
            assertEquals(204, delFuture.get(15, TimeUnit.SECONDS));
            int assignDelStatus = assignDelFuture.get(15, TimeUnit.SECONDS);
            assertTrue(assignDelStatus == 200 || assignDelStatus == 404);
            assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM transactions WHERE transaction_id = ?", Object.class, tx3));
            assertEquals(404, send("GET", "/api/v1/finance/transactions/" + tx3 + "/wallet", null, jwt(101L)).statusCode());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void failureAfterInsertRollsBackEntireAssignmentTransaction() throws Exception {
        long w1 = createWallet(101L, "Rollback Wallet", "CASH", 10000L);
        long txId = createTransaction(101L, "Rollback Tx", "12000.00", 11L);

        AtomicBoolean threwAfterInsert = new AtomicBoolean();
        clearInvocations(repository);
        doAnswer(invocation -> {
            threwAfterInsert.set(true);
            throw new IllegalStateException("QA injected failure after assignment insert");
        }).when(repository).findActiveTransactionWalletView(txId, 101L);

        try {
            var res = send("PUT", "/api/v1/finance/transactions/" + txId + "/wallet",
                    "{\"walletId\":" + w1 + "}", jwt(101L));
            assertEquals(500, res.statusCode());
            assertTrue(threwAfterInsert.get());
            assertEquals(0L, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM transaction_wallet_assignments WHERE transaction_id = ?", Long.class, txId));
        } finally {
            reset(repository);
        }
    }

    @Test
    void migrationUpDownLifecycleAndWalletCategoryTransactionRegressionsPass() throws Exception {
        // Verify Category, Wallet, and Transaction endpoints work together seamlessly
        assertEquals(200, send("GET", "/api/v1/finance/categories", null, jwt(101L)).statusCode());
        long w1 = createWallet(101L, "Regression Wallet", "BANK", 100000L);
        long txId = createTransaction(101L, "Regression Tx", "50000.00", 11L);
        assertEquals(200, send("PUT", "/api/v1/finance/transactions/" + txId + "/wallet",
                "{\"walletId\":" + w1 + "}", jwt(101L)).statusCode());
        assertEquals(200, send("GET", "/api/v1/finance/wallets", null, jwt(101L)).statusCode());
        assertEquals(200, send("GET", "/api/transactions", null, jwt(101L)).statusCode());

        // Verify DOWN migration drops only transaction_wallet_assignments & supporting indexes while preserving users/wallets/transactions
        long usersBefore = jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class);
        long walletsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM wallets", Long.class);
        long txsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class);
        try {
            executeCommentedSqlScript(dataSource, ASSIGNMENT_DOWN);
            assertEquals(0, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'transaction_wallet_assignments'
                    """, Integer.class));
            assertEquals(0, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.STATISTICS
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND ((TABLE_NAME = 'transactions' AND INDEX_NAME = 'uq_transactions_user_tx')
                        OR (TABLE_NAME = 'wallets' AND INDEX_NAME = 'uq_wallets_user_wallet'))
                    """, Integer.class));
            assertEquals(usersBefore, jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class));
            assertEquals(walletsBefore, jdbc.queryForObject("SELECT COUNT(*) FROM wallets", Long.class));
            assertEquals(txsBefore, jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class));
        } finally {
            executeCommentedSqlScript(dataSource, ASSIGNMENT_UP);
        }
    }
}
