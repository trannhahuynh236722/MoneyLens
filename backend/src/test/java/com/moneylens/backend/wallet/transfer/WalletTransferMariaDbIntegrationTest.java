package com.moneylens.backend.wallet.transfer;

import com.moneylens.backend.qa.QaMariaDbSupport;
import com.moneylens.backend.wallet.balance.WalletBalanceService;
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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.crypto.spec.SecretKeySpec;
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
 * Isolated MariaDB 10.4.32 HTTP + InnoDB QA integration suite for Wallet Transfers (MVP-05D3B).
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
@Import(WalletTransferMariaDbIntegrationTest.QaConfig.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WalletTransferMariaDbIntegrationTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    static final Path WALLET_UP = Path.of("docs/migrations/wallets/wallets.up.sql.proposed");
    static final Path WALLET_DOWN = Path.of("docs/migrations/wallets/wallets.down.sql.proposed");
    static final Path ASSIGNMENT_UP = Path.of(
            "docs/migrations/transaction-wallet-assignments/transaction-wallet-assignments.up.sql.proposed");
    static final Path TRANSFERS_UP = Path.of("docs/migrations/wallet-transfers/wallet-transfers.up.sql.proposed");
    static final Path TRANSFERS_DOWN = Path.of("docs/migrations/wallet-transfers/wallet-transfers.down.sql.proposed");
    static final Path TRANSFERS_PREFLIGHT = Path.of(
            "docs/migrations/wallet-transfers/wallet-transfers.preflight.readonly.sql");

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
            @Autowired WalletTransferService transferService,
            @Autowired WalletBalanceService balanceService
    ) throws Exception {
        try (var connection = source.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertNotEquals("moneylens_db", connection.getCatalog());
            assertNotEquals(3306, DATABASE.getMappedPort(3306));
        }
        assertTrue(AopUtils.isAopProxy(transferService), "Transactional advice must be active on WalletTransferService");
        assertTrue(AopUtils.isAopProxy(balanceService), "Transactional advice must be active on WalletBalanceService");

        // Exact migration dependency order:
        // 1. Base QA schema
        new ResourceDatabasePopulator(new ClassPathResource("qa/mariadb-schema.sql")).execute(source);
        // 2. Wallets UP
        executeCommentedSqlScript(source, WALLET_UP);
        // wallet_transfers UP must fail before uq_wallets_user_wallet is added by assignments UP
        assertThrows(SQLException.class, () -> executeCommentedSqlScript(source, TRANSFERS_UP));
        // 3. Transaction-Wallet Assignments UP
        executeCommentedSqlScript(source, ASSIGNMENT_UP);
        // 4. Preflight SQL (read-only) before Wallet Transfers UP
        executeRawSqlStatements(source, Files.readString(TRANSFERS_PREFLIGHT));
        // 5. Wallet Transfers UP
        executeCommentedSqlScript(source, TRANSFERS_UP);
    }

    @BeforeEach
    void resetQaFixture() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertTrue(DATABASE.isRunning());
        }
        SERVER_ERRORS.clear();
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

    private String jwt(long userId) {
        Instant now = Instant.now();
        return jwt(encoder, Long.toString(userId), "moneylens-qa", now.minusSeconds(60), now.plusSeconds(600));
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

    private void seedBulkIncomingTransfers(long userId, long fromWalletId, long toWalletId, long amountEach, int count) {
        String digits = "(SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 "
                + "UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9)";
        String sql = "INSERT INTO wallet_transfers (user_id, from_wallet_id, to_wallet_id, amount, client_uuid, request_hash) "
                + "SELECT ?, ?, ?, ?, LOWER(UUID()), UNHEX(REPEAT('0', 64)) "
                + "FROM " + digits + " d1 CROSS JOIN " + digits + " d2 CROSS JOIN " + digits + " d3 CROSS JOIN " + digits + " d4 "
                + "LIMIT ?";
        int inserted = jdbc.update(sql, userId, fromWalletId, toWalletId, amountEach, count);
        assertEquals(count, inserted);
    }

    @Test
    void jwtSecurityValidationAndSameWalletAndDbConstraintsVerified() throws Exception {
        byte[] otherKey = new byte[32];
        java.util.Arrays.fill(otherKey, (byte) 42);
        var otherSigner = new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(
                new SecretKeySpec(otherKey, "HmacSHA256")));
        Instant now = Instant.now();

        assertEquals(401, send("GET", "/api/v1/finance/wallet-transfers", null, null).statusCode());
        for (String badToken : List.of(
                "invalid",
                jwt(encoder, "101", "moneylens-qa", now.minusSeconds(3600), now.minusSeconds(60)),
                jwt(otherSigner, "101", "moneylens-qa", now.minusSeconds(60), now.plusSeconds(600)),
                jwt(encoder, "101", "wrong-issuer", now.minusSeconds(60), now.plusSeconds(600))
        )) {
            assertEquals(401, send("GET", "/api/v1/finance/wallet-transfers", null, badToken).statusCode());
        }

        // Valid JWT for non-existent user 999 -> 401
        long w1 = createWallet(101L, "Cash 101", "CASH", 500000L);
        long w2 = createWallet(101L, "Bank 101", "BANK", 200000L);
        long w202 = createWallet(202L, "Secret 202", "EWALLET", 900000L);

        assertEquals(401, send("POST", "/api/v1/finance/wallet-transfers",
                "{\"fromWalletId\":" + w1 + ",\"toWalletId\":" + w2 + ",\"amount\":1000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                jwt(999L)).statusCode());

        // Same wallet, zero, negative, fractional, excessive -> 400
        for (String payload : List.of(
                "{\"fromWalletId\":" + w1 + ",\"toWalletId\":" + w1 + ",\"amount\":1000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                "{\"fromWalletId\":" + w1 + ",\"toWalletId\":" + w2 + ",\"amount\":0,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                "{\"fromWalletId\":" + w1 + ",\"toWalletId\":" + w2 + ",\"amount\":-500,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                "{\"fromWalletId\":" + w1 + ",\"toWalletId\":" + w2 + ",\"amount\":100.50,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                "{\"fromWalletId\":" + w1 + ",\"toWalletId\":" + w2 + ",\"amount\":1000000000000000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}"
        )) {
            assertEquals(400, send("POST", "/api/v1/finance/wallet-transfers", payload, jwt(101L)).statusCode());
        }

        // Cross-user source, cross-user destination, missing wallet -> 404 without leaking other user's details
        for (String payload : List.of(
                "{\"fromWalletId\":" + w202 + ",\"toWalletId\":" + w2 + ",\"amount\":1000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                "{\"fromWalletId\":" + w1 + ",\"toWalletId\":" + w202 + ",\"amount\":1000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                "{\"fromWalletId\":" + w1 + ",\"toWalletId\":999999,\"amount\":1000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}"
        )) {
            var res = send("POST", "/api/v1/finance/wallet-transfers", payload, jwt(101L));
            assertEquals(404, res.statusCode());
            assertFalse(res.body().contains("Secret 202"));
        }

        // Database-enforced composite FK & CHECK constraints reject cross-user/same-wallet/invalid amounts directly in SQL!
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO wallet_transfers (user_id, from_wallet_id, to_wallet_id, amount, client_uuid, request_hash)
                VALUES (101, ?, ?, 1000, ?, ?)
                """, w1, w202, UUID.randomUUID().toString(), new byte[32]));
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO wallet_transfers (user_id, from_wallet_id, to_wallet_id, amount, client_uuid, request_hash)
                VALUES (101, ?, ?, 1000, ?, ?)
                """, w1, w1, UUID.randomUUID().toString(), new byte[32]));
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO wallet_transfers (user_id, from_wallet_id, to_wallet_id, amount, client_uuid, request_hash)
                VALUES (101, ?, ?, 0, ?, ?)
                """, w1, w2, UUID.randomUUID().toString(), new byte[32]));

        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM wallet_transfers", Long.class));
        assertTrue(SERVER_ERRORS.isEmpty(), "Unexpected server errors: " + SERVER_ERRORS);
    }

    @Test
    void exactFundsInsufficientNegativeFractionalOverflowArchivedAndIdempotencyVerified() throws Exception {
        long wSrc = createWallet(101L, "Source Cash", "CASH", 100000L);
        long wDst = createWallet(101L, "Dest Bank", "BANK", 250000L);
        long wNeg = createWallet(101L, "Negative", "CASH", 0L);
        long wFrac = createWallet(101L, "Fractional", "CASH", 100000L);
        long wOverFeed = createWallet(101L, "Over Feed", "BANK", 0L);
        long wOverSrc = createWallet(101L, "Over Src", "BANK", 50L);
        long wOverDst = createWallet(101L, "Over Dst", "BANK", 372_036_854_785_025L);
        long wArch = createWallet(101L, "Archived", "EWALLET", 50000L);
        assertEquals(200, send("PATCH", "/api/v1/finance/wallets/" + wArch + "/archive",
                "{\"archived\":true}", jwt(101L)).statusCode());

        long txNeg = createTransaction(101L, "EXPENSE", "Debt", "30000.00", 11L);
        assign(101L, txNeg, wNeg);
        long txFrac = createTransaction(101L, "EXPENSE", "Half", "100.50", 11L);
        assign(101L, txFrac, wFrac);
        // Make wOverSrc exceed Long.MAX_VALUE legally under all CHECK constraints (9,224 x 999,999,999,999,999 > Long.MAX_VALUE)
        seedBulkIncomingTransfers(101L, wOverFeed, wOverSrc, 999_999_999_999_999L, 9224);
        // Make wOverDst currentBalance = Long.MAX_VALUE - 5 legally (372,036,854,785,025 + 9,223 x 999,999,999,999,999)
        seedBulkIncomingTransfers(101L, wOverFeed, wOverDst, 999_999_999_999_999L, 9223);

        // Archived source / dest -> 409
        assertEquals(409, send("POST", "/api/v1/finance/wallet-transfers",
                "{\"fromWalletId\":" + wArch + ",\"toWalletId\":" + wDst + ",\"amount\":1000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                jwt(101L)).statusCode());
        assertEquals(409, send("POST", "/api/v1/finance/wallet-transfers",
                "{\"fromWalletId\":" + wSrc + ",\"toWalletId\":" + wArch + ",\"amount\":1000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                jwt(101L)).statusCode());

        long seededTransfers = jdbc.queryForObject("SELECT COUNT(*) FROM wallet_transfers", Long.class);
        assertEquals(9224L + 9223L, seededTransfers);

        // Insufficient, negative, fractional, overflowing source, overflowing destination -> all 409, zero writes!
        for (String payload : List.of(
                "{\"fromWalletId\":" + wSrc + ",\"toWalletId\":" + wDst + ",\"amount\":100001,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                "{\"fromWalletId\":" + wNeg + ",\"toWalletId\":" + wDst + ",\"amount\":1,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                "{\"fromWalletId\":" + wFrac + ",\"toWalletId\":" + wDst + ",\"amount\":1000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                "{\"fromWalletId\":" + wOverSrc + ",\"toWalletId\":" + wDst + ",\"amount\":10,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                "{\"fromWalletId\":" + wSrc + ",\"toWalletId\":" + wOverDst + ",\"amount\":10,\"clientUuid\":\"" + UUID.randomUUID() + "\"}"
        )) {
            assertEquals(409, send("POST", "/api/v1/finance/wallet-transfers", payload, jwt(101L)).statusCode());
        }
        assertEquals(seededTransfers, jdbc.queryForObject("SELECT COUNT(*) FROM wallet_transfers", Long.class));

        // Exact available funds (100000) -> 201 Created, wSrc drops to 0, wDst becomes 350000
        String sharedUuid = UUID.randomUUID().toString();
        long txCountBefore = jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class);
        var createRes = send("POST", "/api/v1/finance/wallet-transfers",
                "{\"fromWalletId\":" + wSrc + ",\"toWalletId\":" + wDst + ",\"amount\":100000,\"clientUuid\":\"" + sharedUuid + "\",\"note\":\"Sweep\"}",
                jwt(101L));
        assertEquals(201, createRes.statusCode());
        assertEquals("false", createRes.headers().firstValue("Idempotency-Replayed").orElse(null));
        long transferId = json.readTree(createRes.body()).get("transferId").asLong();

        assertEquals(0L, json.readTree(send("GET", "/api/v1/finance/wallets/" + wSrc + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());
        assertEquals(350000L, json.readTree(send("GET", "/api/v1/finance/wallets/" + wDst + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());
        // No income/expense transaction row created!
        assertEquals(txCountBefore, jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class));

        // Retry with same UUID (even though wSrc balance is now 0!) -> 200 OK replay, no second movement!
        var replayRes = send("POST", "/api/v1/finance/wallet-transfers",
                "{\"fromWalletId\":" + wSrc + ",\"toWalletId\":" + wDst + ",\"amount\":100000,\"clientUuid\":\"" + sharedUuid.toUpperCase() + "\",\"note\":\"  Sweep  \"}",
                jwt(101L));
        assertEquals(200, replayRes.statusCode());
        assertEquals("true", replayRes.headers().firstValue("Idempotency-Replayed").orElse(null));
        assertEquals(transferId, json.readTree(replayRes.body()).get("transferId").asLong());
        assertEquals(0L, json.readTree(send("GET", "/api/v1/finance/wallets/" + wSrc + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());

        // Same UUID with different payload -> 409 Conflict
        assertEquals(409, send("POST", "/api/v1/finance/wallet-transfers",
                "{\"fromWalletId\":" + wSrc + ",\"toWalletId\":" + wDst + ",\"amount\":50000,\"clientUuid\":\"" + sharedUuid + "\",\"note\":\"Sweep\"}",
                jwt(101L)).statusCode());

        // Same UUID across DIFFERENT user 202 -> 201 Created cleanly!
        long w202A = createWallet(202L, "202 A", "CASH", 400000L);
        long w202B = createWallet(202L, "202 B", "BANK", 100000L);
        var user202Res = send("POST", "/api/v1/finance/wallet-transfers",
                "{\"fromWalletId\":" + w202A + ",\"toWalletId\":" + w202B + ",\"amount\":100000,\"clientUuid\":\"" + sharedUuid + "\"}",
                jwt(202L));
        assertEquals(201, user202Res.statusCode());

        // Incoming/outgoing history + cross-user GET isolation + archive preservation + ON DELETE RESTRICT
        var histSrc = json.readTree(send("GET", "/api/v1/finance/wallet-transfers?walletId=" + wSrc, null, jwt(101L)).body());
        assertEquals(1, histSrc.size());
        assertEquals(transferId, histSrc.get(0).get("transferId").asLong());
        assertEquals(200, send("GET", "/api/v1/finance/wallet-transfers/" + transferId, null, jwt(101L)).statusCode());
        assertEquals(404, send("GET", "/api/v1/finance/wallet-transfers/" + transferId, null, jwt(202L)).statusCode());

        // Archive wSrc -> history and balance still readable, physical DELETE rejected by fk_wt_from_wallet
        assertEquals(200, send("PATCH", "/api/v1/finance/wallets/" + wSrc + "/archive",
                "{\"archived\":true}", jwt(101L)).statusCode());
        assertEquals(1, json.readTree(send("GET", "/api/v1/finance/wallet-transfers?walletId=" + wSrc, null, jwt(101L)).body()).size());
        assertThrows(DataAccessException.class, () -> jdbc.update("DELETE FROM wallets WHERE wallet_id = ?", wSrc));
        assertTrue(SERVER_ERRORS.isEmpty(), "Unexpected server errors: " + SERVER_ERRORS);
    }

    @Test
    void migrationDownAndReUpBehaviorVerifiedInDisposableQaOnly() throws Exception {
        long w1 = createWallet(101L, "Mig W1", "CASH", 100000L);
        long w2 = createWallet(101L, "Mig W2", "BANK", 100000L);
        assertEquals(201, send("POST", "/api/v1/finance/wallet-transfers",
                "{\"fromWalletId\":" + w1 + ",\"toWalletId\":" + w2 + ",\"amount\":25000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                jwt(101L)).statusCode());

        // WALLET_DOWN must fail while wallet_transfers references wallets
        assertThrows(SQLException.class, () -> executeCommentedSqlScript(dataSource, WALLET_DOWN));
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM wallet_transfers", Long.class));

        long usersBefore = jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class);
        long walletsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM wallets", Long.class);
        try {
            executeCommentedSqlScript(dataSource, TRANSFERS_DOWN);
            assertEquals(0, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wallet_transfers'
                    """, Integer.class));
            assertEquals(usersBefore, jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class));
            assertEquals(walletsBefore, jdbc.queryForObject("SELECT COUNT(*) FROM wallets", Long.class));
        } finally {
            executeCommentedSqlScript(dataSource, TRANSFERS_UP);
        }
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wallet_transfers'
                """, Integer.class));
    }

    @Test
    void failedInsertRollsBackCleanlyLeavingZeroRowsUnchangedBalancesAndNoStaleLocks() throws Exception {
        long w1 = createWallet(101L, "Rollback Src", "CASH", 100000L);
        long w2 = createWallet(101L, "Rollback Dst", "BANK", 25000L);

        jdbc.execute("""
                CREATE TRIGGER trg_qa_fail_transfer_insert
                BEFORE INSERT ON wallet_transfers
                FOR EACH ROW
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'simulated insert failure'
                """);
        try {
            var res = send("POST", "/api/v1/finance/wallet-transfers",
                    "{\"fromWalletId\":" + w1 + ",\"toWalletId\":" + w2 + ",\"amount\":40000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                    jwt(101L));
            assertEquals(500, res.statusCode());
            assertFalse(res.body().contains("wallet_transfers"));
            assertFalse(res.body().contains("simulated insert failure"));
            assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM wallet_transfers", Long.class));
            assertEquals(100000L, json.readTree(send("GET", "/api/v1/finance/wallets/" + w1 + "/balance", null, jwt(101L)).body())
                    .get("currentBalance").asLong());
            assertEquals(25000L, json.readTree(send("GET", "/api/v1/finance/wallets/" + w2 + "/balance", null, jwt(101L)).body())
                    .get("currentBalance").asLong());
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS trg_qa_fail_transfer_insert");
            SERVER_ERRORS.clear();
        }

        // Locks were released cleanly on rollback so the next transfer succeeds immediately
        var okRes = send("POST", "/api/v1/finance/wallet-transfers",
                "{\"fromWalletId\":" + w1 + ",\"toWalletId\":" + w2 + ",\"amount\":40000,\"clientUuid\":\"" + UUID.randomUUID() + "\"}",
                jwt(101L));
        assertEquals(201, okRes.statusCode());
        assertEquals(60000L, json.readTree(send("GET", "/api/v1/finance/wallets/" + w1 + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());
        assertEquals(65000L, json.readTree(send("GET", "/api/v1/finance/wallets/" + w2 + "/balance", null, jwt(101L)).body())
                .get("currentBalance").asLong());
        assertTrue(SERVER_ERRORS.isEmpty(), "Unexpected server errors: " + SERVER_ERRORS);
    }
}
