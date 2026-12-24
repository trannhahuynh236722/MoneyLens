package com.moneylens.backend.wallet.transfer;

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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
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
 * Bounded concurrency QA suite for Wallet Transfers (MVP-05D3B) on disposable MariaDB 10.4.32.
 * Covers double-spend prevention, opposite-direction locking, idempotency races,
 * cross-user empty-gap inserts, and concurrent wallet/transaction mutations.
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
@Import(WalletTransferConcurrencyMariaDbTest.QaConfig.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WalletTransferConcurrencyMariaDbTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    static final Path WALLET_UP = Path.of("docs/migrations/wallets/wallets.up.sql.proposed");
    static final Path ASSIGNMENT_UP = Path.of(
            "docs/migrations/transaction-wallet-assignments/transaction-wallet-assignments.up.sql.proposed");
    static final Path TRANSFERS_UP = Path.of("docs/migrations/wallet-transfers/wallet-transfers.up.sql.proposed");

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
    static void initialize(@Autowired DataSource source) throws Exception {
        try (var connection = source.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertNotEquals("moneylens_db", connection.getCatalog());
            assertNotEquals(3306, DATABASE.getMappedPort(3306));
        }
        new ResourceDatabasePopulator(new ClassPathResource("qa/mariadb-schema.sql")).execute(source);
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
        SERVER_ERRORS.clear();
        clearFinanceRows();
    }

    private void clearFinanceRows() {
        jdbc.update("DELETE FROM wallet_transfers");
        jdbc.update("DELETE FROM transaction_wallet_assignments");
        jdbc.update("DELETE FROM transactions");
        jdbc.update("DELETE FROM wallets");
        jdbc.update("DELETE FROM categories WHERE category_id >= 20");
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

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void concurrentSameSourceAndOppositeDirectionAndSameUuidAcrossUsersPreventOverspendAndDeadlocks() throws Exception {
        var executor = Executors.newFixedThreadPool(4);
        try {
            for (int iter = 1; iter <= 15; iter++) {
                clearFinanceRows();
                SERVER_ERRORS.clear();

                // 1. Concurrent transfers from ONE source (balance 100k, two 70k requests -> EXACTLY 1 wins, 1 gets 409!)
                long wSrc = createWallet(101L, "Src " + iter, "CASH", 100000L);
                long wDst1 = createWallet(101L, "Dst1 " + iter, "BANK", 50000L);
                long wDst2 = createWallet(101L, "Dst2 " + iter, "EWALLET", 50000L);

                var ready1 = new CountDownLatch(2);
                var start1 = new CountDownLatch(1);
                var f1 = executor.submit(() -> {
                    ready1.countDown();
                    assertTrue(start1.await(5, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/wallet-transfers",
                            "{\"fromWalletId\":" + wSrc + ",\"toWalletId\":" + wDst1 + ",\"amount\":70000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                            jwt(101L)).statusCode();
                });
                var f2 = executor.submit(() -> {
                    ready1.countDown();
                    assertTrue(start1.await(5, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/wallet-transfers",
                            "{\"fromWalletId\":" + wSrc + ",\"toWalletId\":" + wDst2 + ",\"amount\":70000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                            jwt(101L)).statusCode();
                });
                assertTrue(ready1.await(5, TimeUnit.SECONDS));
                start1.countDown();
                var statuses1 = List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
                assertEquals(List.of(201, 409), statuses1.stream().sorted().toList(),
                        "Iter " + iter + " statuses=" + statuses1 + " errors=" + SERVER_ERRORS);
                assertEquals(30000L, json.readTree(
                        send("GET", "/api/v1/finance/wallets/" + wSrc + "/balance", null, jwt(101L)).body())
                        .get("currentBalance").asLong());
                assertEquals(200000L, json.readTree(
                        send("GET", "/api/v1/finance/wallets/balances", null, jwt(101L)).body())
                        .get("totalCurrentBalance").asLong());

                // 2. Opposite-direction concurrent transfers (wDst1 -> wDst2 and wDst2 -> wDst1) -> NO deadlock!
                var ready2 = new CountDownLatch(2);
                var start2 = new CountDownLatch(1);
                var fAB = executor.submit(() -> {
                    ready2.countDown();
                    assertTrue(start2.await(5, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/wallet-transfers",
                            "{\"fromWalletId\":" + wDst1 + ",\"toWalletId\":" + wDst2 + ",\"amount\":10000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                            jwt(101L)).statusCode();
                });
                var fBA = executor.submit(() -> {
                    ready2.countDown();
                    assertTrue(start2.await(5, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/wallet-transfers",
                            "{\"fromWalletId\":" + wDst2 + ",\"toWalletId\":" + wDst1 + ",\"amount\":20000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                            jwt(101L)).statusCode();
                });
                assertTrue(ready2.await(5, TimeUnit.SECONDS));
                start2.countDown();
                assertEquals(201, fAB.get(15, TimeUnit.SECONDS));
                assertEquals(201, fBA.get(15, TimeUnit.SECONDS));
                assertEquals(200000L, json.readTree(
                        send("GET", "/api/v1/finance/wallets/balances", null, jwt(101L)).body())
                        .get("totalCurrentBalance").asLong());

                // 3. Concurrent identical UUID (User 101) AND same UUID from User 202 on fresh/sparse table -> NO gap-lock deadlock!
                long w202A = createWallet(202L, "202A " + iter, "CASH", 100000L);
                long w202B = createWallet(202L, "202B " + iter, "BANK", 100000L);
                String sharedUuid = UUID.randomUUID().toString();
                var ready3 = new CountDownLatch(3);
                var start3 = new CountDownLatch(1);
                var u101First = executor.submit(() -> {
                    ready3.countDown();
                    assertTrue(start3.await(5, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/wallet-transfers",
                            "{\"fromWalletId\":" + wSrc + ",\"toWalletId\":" + wDst1 + ",\"amount\":30000,\"clientUuid\":\"" + sharedUuid + "\"}",
                            jwt(101L));
                });
                var u101Dup = executor.submit(() -> {
                    ready3.countDown();
                    assertTrue(start3.await(5, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/wallet-transfers",
                            "{\"fromWalletId\":" + wSrc + ",\"toWalletId\":" + wDst1 + ",\"amount\":30000,\"clientUuid\":\"" + sharedUuid + "\"}",
                            jwt(101L));
                });
                var u202SameUuid = executor.submit(() -> {
                    ready3.countDown();
                    assertTrue(start3.await(5, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/wallet-transfers",
                            "{\"fromWalletId\":" + w202A + ",\"toWalletId\":" + w202B + ",\"amount\":40000,\"clientUuid\":\"" + sharedUuid + "\"}",
                            jwt(202L));
                });
                assertTrue(ready3.await(5, TimeUnit.SECONDS));
                start3.countDown();

                var r1 = u101First.get(15, TimeUnit.SECONDS);
                var r2 = u101Dup.get(15, TimeUnit.SECONDS);
                var r3 = u202SameUuid.get(15, TimeUnit.SECONDS);
                assertEquals(List.of(200, 201), List.of(r1.statusCode(), r2.statusCode()).stream().sorted().toList());
                assertEquals(201, r3.statusCode());
                assertEquals(1L, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM wallet_transfers WHERE user_id = 101 AND client_uuid = ?", Long.class, sharedUuid));
                assertEquals(0L, json.readTree(
                        send("GET", "/api/v1/finance/wallets/" + wSrc + "/balance", null, jwt(101L)).body())
                        .get("currentBalance").asLong());
                assertEquals(200000L, json.readTree(
                        send("GET", "/api/v1/finance/wallets/balances", null, jwt(101L)).body())
                        .get("totalCurrentBalance").asLong());
                assertEquals(200000L, json.readTree(
                        send("GET", "/api/v1/finance/wallets/balances", null, jwt(202L)).body())
                        .get("totalCurrentBalance").asLong());
                assertTrue(SERVER_ERRORS.isEmpty(), "Unexpected server errors in iter " + iter + ": " + SERVER_ERRORS);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void concurrentTransfersVsArchiveOpeningBalanceSoftDeleteAndReassignmentPreserveIntegrity() throws Exception {
        var executor = Executors.newFixedThreadPool(8);
        try {
            for (int iter = 1; iter <= 10; iter++) {
                int runId = iter;
                clearFinanceRows();
                SERVER_ERRORS.clear();

                // Setup 4 isolated pairs of races for user 101 (serialized cleanly without deadlocks)
                long wArchSrc = createWallet(101L, "ArchSrc " + runId, "CASH", 100000L);
                long wArchDst = createWallet(101L, "ArchDst " + runId, "BANK", 50000L);

                long wOpenSrc = createWallet(101L, "OpenSrc " + runId, "CASH", 100000L);
                long wOpenDst = createWallet(101L, "OpenDst " + runId, "BANK", 50000L);

                long wTxSrc = createWallet(101L, "TxSrc " + runId, "CASH", 0L);
                long wTxDst = createWallet(101L, "TxDst " + runId, "BANK", 50000L);
                long txDel = createTransaction(101L, "INCOME", "SoftDel Inc " + runId, "100000.00", 14L);
                assertEquals(200, send("PUT", "/api/v1/finance/transactions/" + txDel + "/wallet",
                        "{\"walletId\":" + wTxSrc + "}", jwt(101L)).statusCode());

                long wReassignSrc = createWallet(101L, "ReSrc " + runId, "CASH", 0L);
                long wReassignOther = createWallet(101L, "ReOth " + runId, "EWALLET", 50000L);
                long txMove = createTransaction(101L, "INCOME", "Move Inc " + runId, "100000.00", 14L);
                assertEquals(200, send("PUT", "/api/v1/finance/transactions/" + txMove + "/wallet",
                        "{\"walletId\":" + wReassignSrc + "}", jwt(101L)).statusCode());

                var ready = new CountDownLatch(8);
                var start = new CountDownLatch(1);

                // Race A: Transfer vs Archive
                var fArchT = executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/wallet-transfers",
                            "{\"fromWalletId\":" + wArchSrc + ",\"toWalletId\":" + wArchDst + ",\"amount\":80000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                            jwt(101L)).statusCode();
                });
                var fArchW = executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return send("PATCH", "/api/v1/finance/wallets/" + wArchSrc + "/archive",
                            "{\"archived\":true}", jwt(101L)).statusCode();
                });

                // Race B: Transfer 80k vs Opening Balance Update (100k -> 20k)
                var fOpenT = executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/wallet-transfers",
                            "{\"fromWalletId\":" + wOpenSrc + ",\"toWalletId\":" + wOpenDst + ",\"amount\":80000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                            jwt(101L)).statusCode();
                });
                var fOpenU = executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return send("PUT", "/api/v1/finance/wallets/" + wOpenSrc,
                            "{\"name\":\"OpenSrc " + runId + "\",\"kind\":\"CASH\",\"openingBalance\":20000}",
                            jwt(101L)).statusCode();
                });

                // Race C: Transfer 80k vs Transaction Soft-Delete (removing 100k income)
                var fDelT = executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/wallet-transfers",
                            "{\"fromWalletId\":" + wTxSrc + ",\"toWalletId\":" + wTxDst + ",\"amount\":80000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                            jwt(101L)).statusCode();
                });
                var fDelTx = executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return send("DELETE", "/api/transactions/" + txDel, null, jwt(101L)).statusCode();
                });

                // Race D: Transfer 80k vs Transaction Reassignment away from wReassignSrc
                var fReT = executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return send("POST", "/api/v1/finance/wallet-transfers",
                            "{\"fromWalletId\":" + wReassignSrc + ",\"toWalletId\":" + wReassignOther + ",\"amount\":80000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                            jwt(101L)).statusCode();
                });
                var fReTx = executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return send("PUT", "/api/v1/finance/transactions/" + txMove + "/wallet",
                            "{\"walletId\":" + wReassignOther + "}", jwt(101L)).statusCode();
                });

                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();

                int archT = fArchT.get(15, TimeUnit.SECONDS);
                assertTrue(archT == 201 || archT == 409, "archT=" + archT);
                assertEquals(200, fArchW.get(15, TimeUnit.SECONDS));

                int openT = fOpenT.get(15, TimeUnit.SECONDS);
                assertTrue(openT == 201 || openT == 409, "openT=" + openT);
                assertEquals(200, fOpenU.get(15, TimeUnit.SECONDS));

                int delT = fDelT.get(15, TimeUnit.SECONDS);
                assertTrue(delT == 201 || delT == 409, "delT=" + delT);
                assertEquals(204, fDelTx.get(15, TimeUnit.SECONDS));

                int reT = fReT.get(15, TimeUnit.SECONDS);
                assertTrue(reT == 201 || reT == 409, "reT=" + reT);
                assertEquals(200, fReTx.get(15, TimeUnit.SECONDS));

                // Verify invariants: if archive won, zero transfer written; if transfer won, historical balance conserved!
                long archCount = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM wallet_transfers WHERE from_wallet_id = ?", Long.class, wArchSrc);
                assertEquals(archT == 201 ? 1L : 0L, archCount);

                long archSrcBal = json.readTree(send("GET", "/api/v1/finance/wallets/" + wArchSrc + "/balance", null, jwt(101L)).body())
                        .get("currentBalance").asLong();
                long archDstBal = json.readTree(send("GET", "/api/v1/finance/wallets/" + wArchDst + "/balance", null, jwt(101L)).body())
                        .get("currentBalance").asLong();
                assertEquals(150000L, archSrcBal + archDstBal);

                // Overall aggregate across all 8 wallets = sum(openingBalances after fOpenU) + 100000 (txMove) + 0 (txDel deleted)
                // = (100000 + 50000 + 20000 + 50000 + 0 + 50000 + 0 + 50000) + 100000 = 420000!
                JsonNode summary = json.readTree(
                        send("GET", "/api/v1/finance/wallets/balances?includeArchived=true", null, jwt(101L)).body());
                assertEquals(420000L, summary.get("totalCurrentBalance").asLong());
                assertTrue(SERVER_ERRORS.isEmpty(), "Unexpected server errors in iter " + iter + ": " + SERVER_ERRORS);
            }
        } finally {
            executor.shutdownNow();
        }
    }
}
