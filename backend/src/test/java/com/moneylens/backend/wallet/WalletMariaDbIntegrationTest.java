package com.moneylens.backend.wallet;

import com.moneylens.backend.qa.QaMariaDbSupport;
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
 * Isolated MariaDB 10.4.32 HTTP + InnoDB + DDL QA integration suite for Wallet Foundation API.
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
@Import(WalletMariaDbIntegrationTest.QaDataSourceConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WalletMariaDbIntegrationTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    static final Path WALLET_MIGRATIONS = Path.of("docs/migrations/wallets");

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
    @MockitoSpyBean private WalletRepository repository;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @BeforeAll
    static void initialize(@Autowired DataSource source, @Autowired WalletService service) throws Exception {
        try (var connection = source.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertNotEquals("moneylens_db", connection.getCatalog());
            assertNotEquals(3306, DATABASE.getMappedPort(3306));
        }
        assertTrue(AopUtils.isAopProxy(service), "Transactional advice must be active on WalletService");
        new ResourceDatabasePopulator(new ClassPathResource("qa/mariadb-schema.sql")).execute(source);
        executeCommentedSqlScript(source, WALLET_MIGRATIONS.resolve("wallets.up.sql.proposed"));
    }

    @BeforeEach
    void resetQaFixture() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertTrue(DATABASE.isRunning());
        }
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

    @Test
    void jwtRequiredAndInvalidTokensRejectedOnAllWalletEndpoints() throws Exception {
        assertEquals(401, send("GET", "/api/v1/finance/wallets", null, null).statusCode());
        assertEquals(401, send("GET", "/api/v1/finance/wallets/1", null, "invalid-token").statusCode());
        assertEquals(401, send("POST", "/api/v1/finance/wallets",
                "{\"name\":\"Cash\",\"kind\":\"CASH\",\"openingBalance\":0}", null).statusCode());
        assertEquals(401, send("PUT", "/api/v1/finance/wallets/1",
                "{\"name\":\"Cash\",\"kind\":\"CASH\",\"openingBalance\":0}", "invalid-token").statusCode());
        assertEquals(401, send("PATCH", "/api/v1/finance/wallets/1/archive",
                "{\"archived\":true}", null).statusCode());
        assertEquals(401, send("PATCH", "/api/v1/finance/wallets/1/default",
                null, "invalid-token").statusCode());
    }

    @Test
    void schemaConstraintsAndDownUpLifecycleVerifiedWithoutTouchingExistingTables() throws Exception {
        var columns = jdbc.queryForList("""
                SELECT COLUMN_NAME, COLUMN_TYPE
                FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wallets'
                ORDER BY ORDINAL_POSITION
                """);
        List<String> colNames = columns.stream().map(r -> r.get("COLUMN_NAME").toString()).toList();
        assertEquals(List.of(
                "wallet_id", "user_id", "client_uuid", "name", "kind",
                "opening_balance", "icon_key", "is_active", "is_default", "created_at", "updated_at"
        ), colNames);
        assertFalse(colNames.contains("current_balance"));

        // MariaDB CHECK constraints reject negative, excessive, blank name, invalid UUID, and archived+default rows
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO wallets(user_id, name, kind, opening_balance) VALUES (101, 'Neg', 'CASH', -1)"));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO wallets(user_id, name, kind, opening_balance) VALUES (101, 'TooBig', 'CASH', 1000000000000000)"));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO wallets(user_id, name, kind, opening_balance) VALUES (101, '   ', 'CASH', 0)"));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO wallets(user_id, name, kind, opening_balance, is_active, is_default) VALUES (101, 'BadDefault', 'CASH', 0, 0, 1)"));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO wallets(user_id, client_uuid, name, kind, opening_balance) VALUES (101, 'not-uuid', 'BadUuid', 'CASH', 0)"));

        // Verify DOWN drops only wallets and leaves users + categories intact, then re-apply UP
        long usersBefore = jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class);
        long categoriesBefore = jdbc.queryForObject("SELECT COUNT(*) FROM categories", Long.class);
        try {
            executeCommentedSqlScript(dataSource, WALLET_MIGRATIONS.resolve("wallets.down.sql.proposed"));
            Integer walletsTableCount = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wallets'
                    """, Integer.class);
            assertEquals(0, walletsTableCount);
            assertEquals(usersBefore, jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class));
            assertEquals(categoriesBefore, jdbc.queryForObject("SELECT COUNT(*) FROM categories", Long.class));
        } finally {
            executeCommentedSqlScript(dataSource, WALLET_MIGRATIONS.resolve("wallets.up.sql.proposed"));
        }
    }

    @Test
    void createAllWalletKindsValidateInputsAndIsolateUsersWithoutTransactions() throws Exception {
        var cashRes = send("POST", "/api/v1/finance/wallets",
                "{\"name\":\"  Tiền mặt  \",\"kind\":\"CASH\",\"openingBalance\":0}", jwt(101));
        assertEquals(201, cashRes.statusCode());
        JsonNode cash = json.readTree(cashRes.body());
        assertEquals("Tiền mặt", cash.get("name").asText());
        assertEquals("CASH", cash.get("kind").asText());
        assertEquals(0L, cash.get("openingBalance").asLong());
        assertEquals("wallet", cash.get("iconKey").asText());
        assertFalse(cash.has("userId"));
        assertFalse(cash.has("currentBalance"));

        var bankRes = send("POST", "/api/v1/finance/wallets",
                "{\"name\":\"Vietcombank\",\"kind\":\"BANK\",\"openingBalance\":999999999999999,\"iconKey\":\"bag\",\"defaultWallet\":true}",
                jwt(101));
        assertEquals(201, bankRes.statusCode());
        JsonNode bank = json.readTree(bankRes.body());
        assertEquals("BANK", bank.get("kind").asText());
        assertEquals(999_999_999_999_999L, bank.get("openingBalance").asLong());
        assertTrue(bank.get("defaultWallet").asBoolean());

        var ewalletRes = send("POST", "/api/v1/finance/wallets",
                "{\"name\":\"MoMo\",\"kind\":\"EWALLET\",\"openingBalance\":150000}", jwt(101));
        assertEquals(201, ewalletRes.statusCode());
        assertEquals("EWALLET", json.readTree(ewalletRes.body()).get("kind").asText());

        // Same name allowed for another user (202)
        assertEquals(201, send("POST", "/api/v1/finance/wallets",
                "{\"name\":\"Tiền mặt\",\"kind\":\"CASH\",\"openingBalance\":20000}", jwt(202)).statusCode());

        // Duplicate name (case-insensitive) for same user -> 409
        assertEquals(409, send("POST", "/api/v1/finance/wallets",
                "{\"name\":\"tiền mặt\",\"kind\":\"CASH\",\"openingBalance\":1000}", jwt(101)).statusCode());

        // Invalid payloads (blank, >50 chars, bad kind, negative, excessive, fractional, unknown userId) -> 400
        for (String bad : List.of(
                "{\"name\":\"   \",\"kind\":\"CASH\",\"openingBalance\":0}",
                "{\"name\":\"" + "x".repeat(51) + "\",\"kind\":\"CASH\",\"openingBalance\":0}",
                "{\"name\":\"BadKind\",\"kind\":\"CARD\",\"openingBalance\":0}",
                "{\"name\":\"Negative\",\"kind\":\"CASH\",\"openingBalance\":-100}",
                "{\"name\":\"Excessive\",\"kind\":\"CASH\",\"openingBalance\":1000000000000000}",
                "{\"name\":\"Fractional\",\"kind\":\"CASH\",\"openingBalance\":100.5}",
                "{\"name\":\"Fractional2\",\"kind\":\"CASH\",\"openingBalance\":100.01}",
                "{\"name\":\"UnknownField\",\"kind\":\"CASH\",\"openingBalance\":0,\"userId\":202}"
        )) {
            assertEquals(400, send("POST", "/api/v1/finance/wallets", bad, jwt(101)).statusCode());
        }

        // List & Get own wallets, ignore userId query param
        var list101 = send("GET", "/api/v1/finance/wallets?userId=202", null, jwt(101));
        assertEquals(200, list101.statusCode());
        assertEquals(3, json.readTree(list101.body()).size());

        long bankId = bank.get("walletId").asLong();
        var getOwn = send("GET", "/api/v1/finance/wallets/" + bankId, null, jwt(101));
        assertEquals(200, getOwn.statusCode());
        assertEquals("Vietcombank", json.readTree(getOwn.body()).get("name").asText());

        // User 202 cannot read or mutate User 101's wallet -> 404 without leakage
        var getForeign = send("GET", "/api/v1/finance/wallets/" + bankId, null, jwt(202));
        assertEquals(404, getForeign.statusCode());
        assertFalse(getForeign.body().contains("Vietcombank"));

        assertEquals(404, send("PUT", "/api/v1/finance/wallets/" + bankId,
                "{\"name\":\"Hijacked\",\"kind\":\"CASH\",\"openingBalance\":0}", jwt(202)).statusCode());
        assertEquals(404, send("PATCH", "/api/v1/finance/wallets/" + bankId + "/archive",
                "{\"archived\":true}", jwt(202)).statusCode());
        assertEquals(404, send("PATCH", "/api/v1/finance/wallets/" + bankId + "/default",
                null, jwt(202)).statusCode());
        assertEquals("Vietcombank", jdbc.queryForObject(
                "SELECT name FROM wallets WHERE wallet_id = ?", String.class, bankId));

        // No transaction or transfer records created
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'transfers'
                """, Integer.class));
    }

    @Test
    void updateArchiveRestoreAndDefaultSwitchingPreserveInvariants() throws Exception {
        long w1 = json.readTree(send("POST", "/api/v1/finance/wallets",
                "{\"name\":\"Cash\",\"kind\":\"CASH\",\"openingBalance\":100000,\"defaultWallet\":true}", jwt(101)).body())
                .get("walletId").asLong();
        long w2 = json.readTree(send("POST", "/api/v1/finance/wallets",
                "{\"name\":\"Bank\",\"kind\":\"BANK\",\"openingBalance\":200000}", jwt(101)).body())
                .get("walletId").asLong();

        // Update metadata on w2
        var updated = send("PUT", "/api/v1/finance/wallets/" + w2,
                "{\"name\":\"Techcombank\",\"kind\":\"EWALLET\",\"openingBalance\":350000,\"iconKey\":\"car\"}", jwt(101));
        assertEquals(200, updated.statusCode());
        JsonNode u2 = json.readTree(updated.body());
        assertEquals("Techcombank", u2.get("name").asText());
        assertEquals("EWALLET", u2.get("kind").asText());
        assertEquals(350000L, u2.get("openingBalance").asLong());
        assertEquals("car", u2.get("iconKey").asText());

        // Switch default from w1 to w2
        var setDefault2 = send("PATCH", "/api/v1/finance/wallets/" + w2 + "/default", null, jwt(101));
        assertEquals(200, setDefault2.statusCode());
        assertTrue(json.readTree(setDefault2.body()).get("defaultWallet").asBoolean());
        assertFalse(jdbc.queryForObject("SELECT is_default FROM wallets WHERE wallet_id = ?", Boolean.class, w1));
        assertTrue(jdbc.queryForObject("SELECT is_default FROM wallets WHERE wallet_id = ?", Boolean.class, w2));

        // Archive current default w2 -> clears is_default, hidden when includeArchived=false, still accessible via GET /{id}
        var archived2 = send("PATCH", "/api/v1/finance/wallets/" + w2 + "/archive", "{\"archived\":true}", jwt(101));
        assertEquals(200, archived2.statusCode());
        assertTrue(json.readTree(archived2.body()).get("archived").asBoolean());
        assertFalse(json.readTree(archived2.body()).get("defaultWallet").asBoolean());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM wallets WHERE user_id = 101 AND is_default = 1", Integer.class));

        // Archived wallet cannot be set as default
        assertEquals(409, send("PATCH", "/api/v1/finance/wallets/" + w2 + "/default", null, jwt(101)).statusCode());
        assertEquals(409, send("PUT", "/api/v1/finance/wallets/" + w2,
                "{\"name\":\"Techcombank\",\"kind\":\"EWALLET\",\"openingBalance\":350000,\"defaultWallet\":true}",
                jwt(101)).statusCode());

        // includeArchived=false hides w2; GET /{id} preserves historical read
        var activeOnly = json.readTree(send("GET", "/api/v1/finance/wallets?includeArchived=false", null, jwt(101)).body());
        assertEquals(1, activeOnly.size());
        assertEquals(w1, activeOnly.get(0).get("walletId").asLong());
        assertEquals(200, send("GET", "/api/v1/finance/wallets/" + w2, null, jwt(101)).statusCode());

        // Restore w2
        var restored2 = send("PATCH", "/api/v1/finance/wallets/" + w2 + "/archive", "{\"archived\":false}", jwt(101));
        assertEquals(200, restored2.statusCode());
        assertTrue(json.readTree(restored2.body()).get("active").asBoolean());
        assertFalse(json.readTree(restored2.body()).get("defaultWallet").asBoolean());
    }

    @Test
    void clientUuidIdempotencyReplaysMatchingCreateRejectsMismatchAndHandlesConcurrency() throws Exception {
        String uuid = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
        String body = "{\"name\":\"Ví MoMo\",\"kind\":\"EWALLET\",\"openingBalance\":500000,\"clientUuid\":\"" + uuid + "\"}";

        var first = send("POST", "/api/v1/finance/wallets", body, jwt(101));
        assertEquals(201, first.statusCode());
        assertEquals("false", first.headers().firstValue("Idempotency-Replayed").orElse(null));
        long walletId = json.readTree(first.body()).get("walletId").asLong();

        // Sequential retry with same clientUuid & payload -> 200 OK, same walletId, no duplicate row
        var retry = send("POST", "/api/v1/finance/wallets", body, jwt(101));
        assertEquals(200, retry.statusCode());
        assertEquals("true", retry.headers().firstValue("Idempotency-Replayed").orElse(null));
        assertEquals(walletId, json.readTree(retry.body()).get("walletId").asLong());
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM wallets WHERE user_id = 101", Long.class));

        // Same clientUuid with different payload -> 409 Conflict
        var mismatch = send("POST", "/api/v1/finance/wallets",
                "{\"name\":\"Ví ZaloPay\",\"kind\":\"EWALLET\",\"openingBalance\":500000,\"clientUuid\":\"" + uuid + "\"}",
                jwt(101));
        assertEquals(409, mismatch.statusCode());

        // User 202 can independently use the exact same clientUuid
        var otherUser = send("POST", "/api/v1/finance/wallets", body, jwt(202));
        assertEquals(201, otherUser.statusCode());
        assertNotEquals(walletId, json.readTree(otherUser.body()).get("walletId").asLong());

        // Concurrent duplicate create using a fresh clientUuid -> 1x 201 + 1x 200 replay, only 1 row inserted
        String raceUuid = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
        String raceBody = "{\"name\":\"Race Wallet\",\"kind\":\"CASH\",\"openingBalance\":1000,\"clientUuid\":\"" + raceUuid + "\"}";
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            List<Callable<Integer>> tasks = List.of(
                    () -> {
                        ready.countDown();
                        assertTrue(start.await(5, TimeUnit.SECONDS));
                        return send("POST", "/api/v1/finance/wallets", raceBody, jwt(101)).statusCode();
                    },
                    () -> {
                        ready.countDown();
                        assertTrue(start.await(5, TimeUnit.SECONDS));
                        return send("POST", "/api/v1/finance/wallets", raceBody, jwt(101)).statusCode();
                    }
            );
            var futures = tasks.stream().map(executor::submit).toList();
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (var f : futures) {
                statuses.add(f.get(15, TimeUnit.SECONDS));
            }
            assertEquals(1, statuses.stream().filter(s -> s == 201).count());
            assertEquals(1, statuses.stream().filter(s -> s == 200).count());
            assertEquals(1L, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM wallets WHERE user_id = 101 AND client_uuid = ?", Long.class, raceUuid));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentDefaultChangesAndArchiveRaceMaintainSingleOrZeroActiveDefault() throws Exception {
        long w1 = json.readTree(send("POST", "/api/v1/finance/wallets",
                "{\"name\":\"Wallet 1\",\"kind\":\"CASH\",\"openingBalance\":1000}", jwt(101)).body())
                .get("walletId").asLong();
        long w2 = json.readTree(send("POST", "/api/v1/finance/wallets",
                "{\"name\":\"Wallet 2\",\"kind\":\"BANK\",\"openingBalance\":2000}", jwt(101)).body())
                .get("walletId").asLong();

        // Race 1: Concurrent PATCH /default on w1 and w2
        var executor = Executors.newFixedThreadPool(2);
        try {
            var ready1 = new CountDownLatch(2);
            var start1 = new CountDownLatch(1);
            var f1 = executor.submit(() -> {
                ready1.countDown();
                assertTrue(start1.await(5, TimeUnit.SECONDS));
                return send("PATCH", "/api/v1/finance/wallets/" + w1 + "/default", null, jwt(101)).statusCode();
            });
            var f2 = executor.submit(() -> {
                ready1.countDown();
                assertTrue(start1.await(5, TimeUnit.SECONDS));
                return send("PATCH", "/api/v1/finance/wallets/" + w2 + "/default", null, jwt(101)).statusCode();
            });
            assertTrue(ready1.await(5, TimeUnit.SECONDS));
            start1.countDown();
            assertEquals(200, f1.get(15, TimeUnit.SECONDS));
            assertEquals(200, f2.get(15, TimeUnit.SECONDS));
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM wallets WHERE user_id = 101 AND is_default = 1", Integer.class));

            // Race 2: Concurrent archive w1 vs setDefault w1
            var ready2 = new CountDownLatch(2);
            var start2 = new CountDownLatch(1);
            var archFuture = executor.submit(() -> {
                ready2.countDown();
                assertTrue(start2.await(5, TimeUnit.SECONDS));
                return send("PATCH", "/api/v1/finance/wallets/" + w1 + "/archive", "{\"archived\":true}", jwt(101)).statusCode();
            });
            var defFuture = executor.submit(() -> {
                ready2.countDown();
                assertTrue(start2.await(5, TimeUnit.SECONDS));
                return send("PATCH", "/api/v1/finance/wallets/" + w1 + "/default", null, jwt(101)).statusCode();
            });
            assertTrue(ready2.await(5, TimeUnit.SECONDS));
            start2.countDown();
            int archStatus = archFuture.get(15, TimeUnit.SECONDS);
            int defStatus = defFuture.get(15, TimeUnit.SECONDS);
            assertEquals(200, archStatus);
            assertTrue(defStatus == 200 || defStatus == 409);
            // Invariant: NEVER archived + default, and at most 1 default wallet
            assertEquals(0, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM wallets WHERE user_id = 101 AND is_active = 0 AND is_default = 1", Integer.class));
            assertTrue(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM wallets WHERE user_id = 101 AND is_default = 1", Integer.class) <= 1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void failureAfterDefaultClearRollsBackEntireInnoDbMutation() throws Exception {
        long w1 = json.readTree(send("POST", "/api/v1/finance/wallets",
                "{\"name\":\"Original Default\",\"kind\":\"CASH\",\"openingBalance\":50000,\"defaultWallet\":true}",
                jwt(101)).body()).get("walletId").asLong();

        long beforeCount = jdbc.queryForObject("SELECT COUNT(*) FROM wallets", Long.class);
        AtomicBoolean threwAfterInsert = new AtomicBoolean();
        clearInvocations(repository);

        doAnswer(invocation -> {
            threwAfterInsert.set(true);
            throw new IllegalStateException("QA injected failure after INSERT");
        }).when(repository).findByIdAndUserId(anyLong(), eq(101L));

        try {
            var res = send("POST", "/api/v1/finance/wallets",
                    "{\"name\":\"Should Rollback\",\"kind\":\"BANK\",\"openingBalance\":10000,\"defaultWallet\":true}",
                    jwt(101));
            assertEquals(500, res.statusCode());
            assertTrue(threwAfterInsert.get());
            assertEquals(beforeCount, jdbc.queryForObject("SELECT COUNT(*) FROM wallets", Long.class));
            // Both INSERT and clearDefaultWallet(101) rolled back!
            assertTrue(jdbc.queryForObject("SELECT is_default FROM wallets WHERE wallet_id = ?", Boolean.class, w1));
        } finally {
            reset(repository);
        }
    }

    @Test
    void existingCategoryAndTransactionApisWorkWithoutRegression() throws Exception {
        var catRes = send("GET", "/api/v1/finance/categories", null, jwt(101));
        assertEquals(200, catRes.statusCode());
        assertTrue(json.readTree(catRes.body()).size() >= 1);

        var txCreate = send("POST", "/api/transactions",
                "{\"transactionType\":\"EXPENSE\",\"title\":\"QA Coffee\",\"amount\":25000.00,\"transactionDate\":\"2026-11-28T09:00:00\",\"categoryId\":11}",
                jwt(101));
        assertEquals(201, txCreate.statusCode());
        var txList = send("GET", "/api/transactions", null, jwt(101));
        assertEquals(200, txList.statusCode());
        assertEquals(1, json.readTree(txList.body()).size());
    }
}
