package com.moneylens.backend.smartsnap.scan;

import com.moneylens.backend.MoneylensBackendApplication;
import com.moneylens.backend.qa.QaMariaDbSupport;
import com.moneylens.backend.smartsnap.scan.dto.ConfirmScanTransactionRequest;
import com.moneylens.backend.transaction.TransactionRepository;
import com.moneylens.backend.wallet.assignment.TransactionWalletService;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

/**
 * Isolated MariaDB 10.4.32 InnoDB + DDL + Atomicity + Idempotency + Concurrency + Compatibility
 * integration verification suite for SS-02P Scan Transaction Foundation.
 * Opt-in only (-Dmoneylens.mariadb.qa=true). Never connects to port 3306 or moneylens_db.
 */
@EnabledIfSystemProperty(named = "moneylens.mariadb.qa", matches = "true")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-qa",
        "spring.sql.init.mode=never",
        "moneylens.transactions.idempotency.enabled=false",
        "moneylens.smartsnap.credits.enabled=false",
        "moneylens.smartsnap.scan-transactions.enabled=true"
})
@Import(SmartSnapScanTransactionMariaDbIntegrationTest.QaDataSourceConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SmartSnapScanTransactionMariaDbIntegrationTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    private static final Path RECEIPT_STORAGE = Path.of(System.getProperty("java.io.tmpdir"),
            "moneylens-vision09-receipts-" + UUID.randomUUID()).toAbsolutePath().normalize();

    @DynamicPropertySource
    static void configureReceiptStorage(DynamicPropertyRegistry registry) {
        registry.add("moneylens.receipts.enabled", () -> "true");
        registry.add("moneylens.receipts.storage", RECEIPT_STORAGE::toString);
    }

    static final String STRICT_PROD_SQL_MODE =
            "IGNORE_SPACE,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,NO_ENGINE_SUBSTITUTION";

    @Container
    static final MariaDBContainer DATABASE = new MariaDBContainer(QaMariaDbSupport.IMAGE)
            .withCommand("--sql-mode=" + STRICT_PROD_SQL_MODE)
            .withDatabaseName(QA_DATABASE)
            .withUsername("qa_user")
            .withPassword(UUID.randomUUID().toString())
            .withReuse(false);

    static Connection connectStrictQa() throws SQLException {
        Connection conn = QaMariaDbSupport.connect(DATABASE, QA_DATABASE);
        try (var st = conn.createStatement()) {
            st.execute("SET SESSION sql_mode='" + STRICT_PROD_SQL_MODE + "'");
        } catch (SQLException ex) {
            conn.close();
            throw ex;
        }
        return conn;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class QaDataSourceConfiguration {
        static volatile boolean storageUnavailable;
        @Bean
        DataSource dataSource() {
            return new AbstractDataSource() {
                @Override
                public Connection getConnection() throws SQLException {
                    if (storageUnavailable) throw new java.sql.SQLNonTransientConnectionException("QA connection fault");
                    return connectStrictQa();
                }

                @Override
                public Connection getConnection(String username, String password) throws SQLException {
                    throw new SQLException("QA datasource credential overrides are forbidden");
                }
            };
        }
    }

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtEncoder jwtEncoder;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    TransactionRepository transactionRepository;

    @MockitoSpyBean
    SmartSnapScanTransactionRepository scanRepositorySpy;

    @MockitoSpyBean
    TransactionWalletService walletServiceSpy;

    private final HttpClient http = HttpClient.newHttpClient();

    private static final String BASE_FINANCE_DDL = """


            CREATE TABLE categories (
              category_id BIGINT NOT NULL AUTO_INCREMENT,
              user_id BIGINT DEFAULT NULL,
              name VARCHAR(80) NOT NULL,
              type ENUM('INCOME','EXPENSE') NOT NULL,
              icon_key VARCHAR(80) DEFAULT NULL,
              color_hex CHAR(7) DEFAULT NULL,
              is_default TINYINT(1) NOT NULL DEFAULT 0,
              is_active TINYINT(1) NOT NULL DEFAULT 1,
              created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP(),
              updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP() ON UPDATE CURRENT_TIMESTAMP(),
              PRIMARY KEY (category_id),
              UNIQUE KEY uq_user_category (user_id, name, type),
              KEY idx_categories_user (user_id),
              KEY idx_categories_type (type),
              CONSTRAINT fk_categories_user FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE
            ) ENGINE=InnoDB AUTO_INCREMENT=20 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

            CREATE TABLE transactions (
              transaction_id BIGINT NOT NULL AUTO_INCREMENT,
              user_id BIGINT NOT NULL,
              category_id BIGINT DEFAULT NULL,
              source_snap_id BIGINT DEFAULT NULL,
              transaction_type ENUM('INCOME','EXPENSE') NOT NULL,
              title VARCHAR(180) NOT NULL,
              amount DECIMAL(15,2) NOT NULL,
              merchant_name VARCHAR(180) DEFAULT NULL,
              transaction_date DATETIME NOT NULL,
              note TEXT DEFAULT NULL,
              source_type ENUM('MANUAL','PRODUCT_SCAN','RECEIPT_SCAN','BASKET_SCAN','BARCODE_SCAN') NOT NULL DEFAULT 'MANUAL',
              created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP(),
              updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP() ON UPDATE CURRENT_TIMESTAMP(),
              deleted_at DATETIME DEFAULT NULL,
              PRIMARY KEY (transaction_id),
              KEY fk_transactions_snap (source_snap_id),
              KEY idx_transactions_user (user_id),
              KEY idx_transactions_user_date (user_id, transaction_date),
              KEY idx_transactions_category (category_id),
              KEY idx_transactions_type (transaction_type),
              KEY idx_transactions_source (source_type),
              CONSTRAINT fk_transactions_category FOREIGN KEY (category_id) REFERENCES categories (category_id) ON DELETE SET NULL,
              CONSTRAINT fk_transactions_snap FOREIGN KEY (source_snap_id) REFERENCES snaps (snap_id) ON DELETE SET NULL,
              CONSTRAINT fk_transactions_user FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE,
              CONSTRAINT chk_transaction_amount CHECK (amount > 0)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
            """;

    @AfterAll
    static void cleanReceiptStorage() throws IOException {
        if (!Files.exists(RECEIPT_STORAGE)) return;
        try (var paths = Files.walk(RECEIPT_STORAGE)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try { Files.deleteIfExists(path); } catch (IOException ex) { throw new RuntimeException(ex); }
            });
        }
    }

    @BeforeAll
    static void applyProposedDdlOnIsolatedContainer() throws Exception {
        assertTrue(DATABASE.isRunning(), "Disposable MariaDB container must be running");
        assertNotEquals(3306, DATABASE.getMappedPort(3306), "QA container must never bind port 3306");

        try (Connection conn = connectStrictQa()) {
            assertEquals(QA_DATABASE, conn.getCatalog());
            assertNotEquals("moneylens_db", conn.getCatalog());

            new ResourceDatabasePopulator(new ClassPathResource("qa/auth-users-contract.sql")).populate(conn);
            new ResourceDatabasePopulator(new ClassPathResource("qa/smart-snap-core.sql")).populate(conn);
            executeSqlBlock(conn, BASE_FINANCE_DDL);

            // Apply existing Finance prerequisite migrations (wallets, transaction_wallet_assignments, wallet_transfers)
            executeCommentedDdlFile(conn, resolveMigration("docs/migrations/wallets/wallets.up.sql.proposed"));
            executeCommentedDdlFile(conn, resolveMigration("docs/migrations/transaction-wallet-assignments/transaction-wallet-assignments.up.sql.proposed"));
            executeCommentedDdlFile(conn, resolveMigration("docs/migrations/wallet-transfers/wallet-transfers.up.sql.proposed"));

            // Verify version + database isolation + STRICT_TRANS_TABLES active
            try (var st = conn.createStatement(); var rs = st.executeQuery("SELECT VERSION(), DATABASE(), @@SESSION.sql_mode")) {
                assertTrue(rs.next());
                assertTrue(rs.getString(1).startsWith("10.4.32-MariaDB"), "Expected MariaDB 10.4.32");
                assertEquals(QA_DATABASE, rs.getString(2));
                assertTrue(rs.getString(3).contains("STRICT_TRANS_TABLES"), "STRICT_TRANS_TABLES must be active");
            }
            assertEquals(10, countAllSnapsColumns(conn), "Base snaps fixture must match all 10 production columns");

            // Execute exact read-only preflight script before UP migration
            Path preflightFile = resolveMigration("docs/migrations/smart-snap-tx-link/smart-snap-tx-link.preflight.readonly.sql");
            executeSqlBlock(conn, Files.readString(preflightFile));

            // Apply exact proposed SS-02P UP DDL -> verify -> test DOWN DDL -> re-apply UP DDL
            Path upFile = resolveMigration("docs/migrations/smart-snap-tx-link/smart-snap-tx-link.up.sql.proposed");
            Path downFile = resolveMigration("docs/migrations/smart-snap-tx-link/smart-snap-tx-link.down.sql.proposed");

            executeCommentedDdlFile(conn, upFile);
            assertEquals(2, countSs02pTables(conn));
            assertEquals(2, countSnapsAdditiveColumns(conn));
            assertEquals(12, countAllSnapsColumns(conn));
            assertFalse(hasColumn(conn, "snaps", "scan_source_type"), "scan_source_type must not be added to snaps");

            executeCommentedDdlFile(conn, downFile);
            assertEquals(0, countSs02pTables(conn));
            assertEquals(0, countSnapsAdditiveColumns(conn));
            assertEquals(10, countAllSnapsColumns(conn));

            executeCommentedDdlFile(conn, upFile);
            assertEquals(2, countSs02pTables(conn));
            assertEquals(2, countSnapsAdditiveColumns(conn));
            QaMariaDbSupport.applyTransactionItemsMigration(conn);
        }
    }

    @Test
    void itemizedBasketAndReceiptKeepConfirmedTotalAndReplayWithoutDuplicates() throws Exception {
        String token = bearer(101L);
        for (String source : List.of("BASKET_SCAN", "RECEIPT_SCAN")) {
            String breakdown = source.equals("RECEIPT_SCAN")
                    ? ",\"receiptBreakdown\":{\"discountAmount\":4000,\"taxAmount\":10000,\"vatMode\":\"INCLUSIVE\"}"
                    : "";
            String body = """
                    {"clientUuid":"%s","sourceType":"%s","title":"QA items","amount":115000,
                     "transactionDate":"2026-04-15T09:30:00","categoryId":11,"items":[
                       {"itemName":"Táo","unit":"kg","quantity":0.500,"unitPrice":200000,"lineTotal":1},
                       {"itemName":"Trà","quantity":1,"lineTotal":20000}
                     ]%s}
                    """.formatted(UUID.randomUUID(), source, breakdown);
            String key = UUID.randomUUID().toString();
            var first = postConfirm(token, key, body);
            assertEquals(201, first.statusCode(), first.body());
            var result = objectMapper.readTree(first.body());
            long id = result.get("transactionId").asLong();
            assertEquals(115000, result.get("amount").asInt());
            assertEquals(100000, result.at("/items/0/lineTotal").asInt());
            assertEquals(source.equals("BASKET_SCAN") ? 120000 : 116000,
                    result.get("calculatedItemsTotal").asInt());
            assertEquals("CONFIRMED_TOTAL_DIFFERS", result.get("itemTotalWarning").asString());
            var replay = postConfirm(token, key, body);
            assertEquals(200, replay.statusCode(), replay.body());
            assertEquals(first.body(), replay.body());
            assertEquals(409, postConfirm(token, key, body.replace("Táo", "Cam")).statusCode());
            var detail = getJson(token, "/api/transactions/" + id);
            assertEquals(200, detail.statusCode(), detail.body());
            var detailJson = objectMapper.readTree(detail.body());
            assertEquals(result.get("items"), detailJson.get("items"));
            assertEquals(result.get("calculatedItemsTotal"), detailJson.get("calculatedItemsTotal"));
            assertEquals(result.get("itemTotalWarning"), detailJson.get("itemTotalWarning"));
            assertEquals(404, getJson(bearer(202L), "/api/transactions/" + id).statusCode());
        }
        assertEquals(2, count("transactions", 101L));
        assertEquals(4, count("transaction_items", 101L));
    }

    @Test
    void receiptImagePutGetAndCrossAccountReadAreIsolated() throws Exception {
        var created = postConfirm(bearer(101L), UUID.randomUUID().toString(),
                validPayloadJson(UUID.randomUUID().toString(), 1001L));
        assertEquals(201, created.statusCode(), created.body());
        long transactionId = objectMapper.readTree(created.body()).get("transactionId").asLong();

        var image = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, 0xFF112233);
        var jpegOutput = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, "jpeg", jpegOutput));
        byte[] jpeg = jpegOutput.toByteArray();

        var upload = HttpRequest.newBuilder(URI.create(
                        baseUrl("/api/transactions/" + transactionId + "/receipt-image")))
                .header("Authorization", "Bearer " + bearer(101L))
                .header("Content-Type", "image/jpeg")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(jpeg))
                .build();
        assertEquals(204, http.send(upload, HttpResponse.BodyHandlers.discarding()).statusCode());

        var ownerRead = HttpRequest.newBuilder(URI.create(
                        baseUrl("/api/transactions/" + transactionId + "/receipt-image")))
                .header("Authorization", "Bearer " + bearer(101L))
                .GET()
                .build();
        var ownerResponse = http.send(ownerRead, HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, ownerResponse.statusCode());
        assertArrayEquals(jpeg, ownerResponse.body());

        var otherUserRead = HttpRequest.newBuilder(URI.create(
                        baseUrl("/api/transactions/" + transactionId + "/receipt-image")))
                .header("Authorization", "Bearer " + bearer(202L))
                .GET()
                .build();
        assertEquals(404, http.send(otherUserRead, HttpResponse.BodyHandlers.discarding()).statusCode());
        assertTrue(Files.isRegularFile(RECEIPT_STORAGE.resolve("101").resolve(transactionId + ".jpg")));
        assertFalse(Files.exists(RECEIPT_STORAGE.resolve("202").resolve(transactionId + ".jpg")));
    }

    @Test
    void rollsBackConfirmationWhenDatabaseRejectsAnItem() throws Exception {
        jdbc.execute("""
                CREATE TRIGGER reject_qa_transaction_item BEFORE INSERT ON transaction_items
                FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'QA item insert failure'
                """);
        try {
            String body = """
                    {"clientUuid":"%s","sourceType":"BASKET_SCAN","title":"QA rollback","amount":115000,
                     "transactionDate":"2026-04-15T09:30:00","categoryId":11,"walletId":1001,
                     "items":[{"itemName":"Táo","quantity":1,"unitPrice":115000}]}
                    """.formatted(UUID.randomUUID());
            var response = postConfirm(bearer(101L), UUID.randomUUID().toString(), body);
            assertTrue(response.statusCode() >= 400, response.body());
            assertZeroScanArtifactsForUser(101L);
            assertEquals(0, count("transaction_items", 101L));
        } finally {
            jdbc.execute("DROP TRIGGER reject_qa_transaction_item");
        }
    }

    @BeforeEach
    void resetSeedData() {
        Mockito.reset(scanRepositorySpy, walletServiceSpy);

        jdbc.update("DELETE FROM smart_snap_scan_confirm_idempotency");
        jdbc.update("DELETE FROM smart_snap_transaction_links");
        jdbc.update("DELETE FROM wallet_transfers");
        jdbc.update("DELETE FROM transaction_wallet_assignments");
        jdbc.update("DELETE FROM transactions");
        jdbc.update("DELETE FROM snaps");
        jdbc.update("DELETE FROM wallets");
        jdbc.update("DELETE FROM categories");
        jdbc.update("DELETE FROM users");

        jdbc.update("""
                INSERT INTO users(user_id, full_name, email, password_hash, auth_provider, account_status) VALUES
                (101, 'QA Scan User 101', 'scan101@example.com', '$2a$04$dummyhashdummyhashdummyhashdummyhashdummyhashdummyha', 'LOCAL', 'ACTIVE'),
                (202, 'QA Scan User 202', 'scan202@example.com', '$2a$04$dummyhashdummyhashdummyhashdummyhashdummyhashdummyha', 'LOCAL', 'ACTIVE'),
                (303, 'QA Locked User 303', 'scan303@example.com', '$2a$04$dummyhashdummyhashdummyhashdummyhashdummyhashdummyha', 'LOCAL', 'LOCKED')
                """);

        jdbc.update("""
                INSERT INTO categories(category_id, user_id, name, type, icon_key, color_hex, is_default, is_active) VALUES
                (10, NULL, 'Shared Dining', 'EXPENSE', 'food', '#FFE9CF', 0, 1),
                (11, 101, 'User101 Expense', 'EXPENSE', 'food', '#E3F1FF', 1, 1),
                (12, 202, 'User202 Expense', 'EXPENSE', 'car', '#FBE2EC', 1, 1),
                (13, 101, 'User101 Inactive Expense', 'EXPENSE', 'other', NULL, 0, 0),
                (14, 101, 'User101 Income', 'INCOME', 'wallet', '#E3F3ED', 0, 1)
                """);

        jdbc.update("""
                INSERT INTO wallets(wallet_id, user_id, name, kind, opening_balance, is_default, is_active) VALUES
                (1001, 101, 'User101 Cash', 'CASH', 500000, 1, 1),
                (1002, 101, 'User101 Bank', 'BANK', 1000000, 0, 1),
                (1003, 101, 'User101 Archived', 'EWALLET', 200000, 0, 0),
                (2001, 202, 'User202 Cash', 'CASH', 300000, 1, 1)
                """);
    }

    // ==================== GROUP A: SUCCESSFUL CONFIRMATION ====================

    @Test
    void groupA_confirmsAllFourScanSourceTypesWithWalletUnassignedAndExistingSnapReuse() throws Exception {
        String token101 = bearer(101L);

        // 1. RECEIPT_SCAN with active wallet 1002 (non-default)
        String receiptClientUuid = UUID.randomUUID().toString();
        var receiptResp = postConfirm(token101, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "sourceType": "RECEIPT_SCAN",
                  "title": "Highlands Coffee Receipt",
                  "amount": 55000.00,
                  "transactionDate": "2026-04-15T09:30:00",
                  "categoryId": 11,
                  "walletId": 1002,
                  "merchantName": "Highlands Coffee",
                  "note": "Morning iced coffee"
                }
                """.formatted(receiptClientUuid));
        assertEquals(201, receiptResp.statusCode(), receiptResp.body());
        assertEquals("false", receiptResp.headers().firstValue("Idempotency-Replayed").orElse(""));
        JsonNode receiptJson = objectMapper.readTree(receiptResp.body());
        long receiptTxId = receiptJson.get("transactionId").asLong();
        long receiptSnapId = receiptJson.get("snapId").asLong();
        assertEquals("RECEIPT_SCAN", receiptJson.get("sourceType").asString());
        assertEquals("EXPENSE", receiptJson.get("transactionType").asString());
        assertEquals(1002L, receiptJson.get("walletId").asLong());
        assertTrue(receiptJson.get("walletAssigned").asBoolean());

        // Verify persisted DB linkage and truthful metadata-only snap
        var txRow = jdbc.queryForMap("SELECT source_snap_id, source_type, transaction_type, merchant_name, amount FROM transactions WHERE transaction_id = ?", receiptTxId);
        assertEquals(receiptSnapId, ((Number) txRow.get("source_snap_id")).longValue());
        assertEquals("RECEIPT_SCAN", txRow.get("source_type"));
        assertEquals("EXPENSE", txRow.get("transaction_type"));
        assertEquals("Highlands Coffee", txRow.get("merchant_name"));
        assertEquals(0, new BigDecimal("55000.00").compareTo((BigDecimal) txRow.get("amount")));

        var snapRow = jdbc.queryForMap(
                "SELECT user_id, image_url, scan_type, status, confirmed_at, client_uuid, image_storage_mode FROM snaps WHERE snap_id = ?",
                receiptSnapId);
        assertEquals(101L, ((Number) snapRow.get("user_id")).longValue());
        assertNull(snapRow.get("image_url"), "METADATA_ONLY snap must keep image_url NULL");
        assertEquals("RECEIPT", snapRow.get("scan_type"));
        assertEquals("CONFIRMED", snapRow.get("status"));
        assertNotNull(snapRow.get("confirmed_at"), "confirmed_at must be populated upon confirmation");
        assertEquals(receiptClientUuid, snapRow.get("client_uuid"));
        assertEquals("METADATA_ONLY", snapRow.get("image_storage_mode"));

        // 2. PRODUCT_SCAN with walletId = null -> MUST stay unassigned, NEVER silently choose default wallet 1001
        var productResp = postConfirm(token101, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "sourceType": "PRODUCT_SCAN",
                  "title": "Vinamilk Fresh Milk",
                  "amount": 32000,
                  "transactionDate": "2026-04-15T10:00:00",
                  "categoryId": 10,
                  "walletId": null,
                  "merchantName": "WinMart"
                }
                """.formatted(UUID.randomUUID()));
        assertEquals(201, productResp.statusCode(), productResp.body());
        JsonNode productJson = objectMapper.readTree(productResp.body());
        long productSnapId = productJson.get("snapId").asLong();
        assertEquals("PRODUCT_SCAN", productJson.get("sourceType").asString());
        assertTrue(productJson.get("walletId").isNull());
        assertFalse(productJson.get("walletAssigned").asBoolean());
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM transaction_wallet_assignments WHERE transaction_id = ?",
                Integer.class, productJson.get("transactionId").asLong()));
        var productSnapRow = jdbc.queryForMap("SELECT image_url, scan_type, status, confirmed_at FROM snaps WHERE snap_id = ?", productSnapId);
        assertNull(productSnapRow.get("image_url"));
        assertEquals("PRODUCT", productSnapRow.get("scan_type"));
        assertEquals("CONFIRMED", productSnapRow.get("status"));
        assertNotNull(productSnapRow.get("confirmed_at"));

        // 3. BARCODE_SCAN reusing an existing user-owned PENDING Snap row (starts PENDING with confirmed_at NULL)
        jdbc.update("INSERT INTO snaps(snap_id, user_id, scan_type) VALUES (777, 101, 'BARCODE')");
        var beforeSnap777 = jdbc.queryForMap("SELECT status, confirmed_at, image_url FROM snaps WHERE snap_id = 777");
        assertEquals("PENDING", beforeSnap777.get("status"), "New Snap must start in PENDING status");
        assertNull(beforeSnap777.get("confirmed_at"), "Unconfirmed Snap must have confirmed_at NULL");
        assertNull(beforeSnap777.get("image_url"));

        String barcodeClientUuid = UUID.randomUUID().toString();
        var barcodeResp = postConfirm(token101, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "snapId": 777,
                  "sourceType": "BARCODE_SCAN",
                  "title": "Instant Noodles Pack",
                  "amount": 18000.00,
                  "transactionDate": "2026-04-15T11:00:00",
                  "categoryId": 11,
                  "walletId": 1001
                }
                """.formatted(barcodeClientUuid));
        assertEquals(201, barcodeResp.statusCode(), barcodeResp.body());
        JsonNode barcodeJson = objectMapper.readTree(barcodeResp.body());
        assertEquals(777L, barcodeJson.get("snapId").asLong());
        assertEquals("BARCODE_SCAN", barcodeJson.get("sourceType").asString());
        var afterSnap777 = jdbc.queryForMap("SELECT client_uuid, scan_type, status, confirmed_at, image_url FROM snaps WHERE snap_id = 777");
        assertEquals(barcodeClientUuid, afterSnap777.get("client_uuid"));
        assertEquals("BARCODE", afterSnap777.get("scan_type"));
        assertEquals("CONFIRMED", afterSnap777.get("status"));
        assertNotNull(afterSnap777.get("confirmed_at"));
        assertNull(afterSnap777.get("image_url"));

        // 4. BASKET_SCAN with active wallet 1002
        var basketResp = postConfirm(token101, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "sourceType": "BASKET_SCAN",
                  "title": "Weekly Market Basket",
                  "amount": 120000.00,
                  "transactionDate": "2026-04-15T12:00:00",
                  "categoryId": 10,
                  "walletId": 1002,
                  "merchantName": "Co.opmart"
                }
                """.formatted(UUID.randomUUID()));
        assertEquals(201, basketResp.statusCode(), basketResp.body());
        JsonNode basketJson = objectMapper.readTree(basketResp.body());
        assertEquals("BASKET_SCAN", basketJson.get("sourceType").asString());
        var basketSnapRow = jdbc.queryForMap(
                "SELECT image_url, scan_type, status, confirmed_at FROM snaps WHERE snap_id = ?",
                basketJson.get("snapId").asLong());
        assertNull(basketSnapRow.get("image_url"));
        assertEquals("BASKET", basketSnapRow.get("scan_type"));
        assertEquals("CONFIRMED", basketSnapRow.get("status"));
        assertNotNull(basketSnapRow.get("confirmed_at"));

        // Verify WalletBalanceController reflects exact single deduction per assigned scan transaction
        var balance1002 = getJson(token101, "/api/v1/finance/wallets/1002/balance");
        assertEquals(200, balance1002.statusCode());
        JsonNode bal1002 = objectMapper.readTree(balance1002.body());
        assertEquals(1000000L, bal1002.get("openingBalance").asLong());
        assertEquals(175000L, bal1002.get("totalAssignedExpense").asLong()); // 55,000 + 120,000
        assertEquals(825000L, bal1002.get("currentBalance").asLong());
        assertEquals(2L, bal1002.get("assignedTransactionCount").asLong());

        var balance1001 = getJson(token101, "/api/v1/finance/wallets/1001/balance");
        JsonNode bal1001 = objectMapper.readTree(balance1001.body());
        assertEquals(482000L, bal1001.get("currentBalance").asLong()); // 500,000 - 18,000 (product scan stayed unassigned)
        assertEquals(1L, bal1001.get("assignedTransactionCount").asLong());

        // Verify User 202's data and wallet balance are completely unaffected
        assertZeroScanArtifactsForUser(202L);
        var balance2001 = objectMapper.readTree(getJson(bearer(202L), "/api/v1/finance/wallets/2001/balance").body());
        assertEquals(300000L, balance2001.get("currentBalance").asLong());
        assertEquals(0L, balance2001.get("assignedTransactionCount").asLong());
    }

    // ==================== GROUP B: ATOMICITY & ROLLBACK ====================

    @Test
    void groupB_rollsBackEntireTransactionWhenFailureOccursAfterSnapTransactionOrDuringWalletAssignment() throws Exception {
        String token101 = bearer(101L);

        // Verify insertMetadataOnlySnap creates initial Snap in PENDING state (image_url=NULL, confirmed_at=NULL)
        long standalonePendingSnapId = scanRepositorySpy.insertMetadataOnlySnap(
                101L, UUID.randomUUID().toString(), SmartSnapScanSourceType.RECEIPT_SCAN);
        var pendingRow = jdbc.queryForMap(
                "SELECT status, confirmed_at, image_url, scan_type, image_storage_mode FROM snaps WHERE snap_id = ?",
                standalonePendingSnapId);
        assertEquals("PENDING", pendingRow.get("status"));
        assertNull(pendingRow.get("confirmed_at"));
        assertNull(pendingRow.get("image_url"));
        assertEquals("RECEIPT", pendingRow.get("scan_type"));
        assertEquals("METADATA_ONLY", pendingRow.get("image_storage_mode"));
        jdbc.update("DELETE FROM snaps WHERE snap_id = ?", standalonePendingSnapId);

        // Case B1: Failure right after Snap creation (during transaction insert)
        doThrow(new RuntimeException("Simulated DB failure after snap creation"))
                .when(scanRepositorySpy)
                .insertScanExpenseTransaction(anyLong(), anyLong(), anyLong(), any(), anyString(), any(), any(), any(), any());

        var r1 = postConfirm(token101, UUID.randomUUID().toString(), validPayloadJson(UUID.randomUUID().toString(), 1001L));
        assertEquals(500, r1.statusCode());
        assertZeroScanArtifactsForUser(101L);
        Mockito.reset(scanRepositorySpy, walletServiceSpy);

        // Case B2: Failure right after Transaction insertion (during link insert)
        doThrow(new RuntimeException("Simulated DB failure after transaction insert"))
                .when(scanRepositorySpy)
                .insertSnapTransactionLink(anyLong(), anyLong(), anyLong(), anyString(), any());

        var r2 = postConfirm(token101, UUID.randomUUID().toString(), validPayloadJson(UUID.randomUUID().toString(), 1001L));
        assertEquals(500, r2.statusCode());
        assertZeroScanArtifactsForUser(101L);
        Mockito.reset(scanRepositorySpy, walletServiceSpy);

        // Case B3: Failure during Wallet assignment inside shared ACID transaction
        doThrow(new RuntimeException("Simulated wallet assignment failure"))
                .when(walletServiceSpy)
                .assignForSubject(anyString(), anyLong(), any());

        var r3 = postConfirm(token101, UUID.randomUUID().toString(), validPayloadJson(UUID.randomUUID().toString(), 1001L));
        assertEquals(500, r3.statusCode());
        assertZeroScanArtifactsForUser(101L);
        Mockito.reset(scanRepositorySpy, walletServiceSpy);

        // Case B4: Failure during confirmation of an existing PENDING Snap -> Snap stays PENDING (confirmed_at NULL),
        //          no drift between Snap, Transaction, Link, Wallet Assignment, or Idempotency
        jdbc.update("INSERT INTO snaps(snap_id, user_id, scan_type) VALUES (778, 101, 'RECEIPT')");
        doThrow(new RuntimeException("Simulated failure after markSnapConfirmed"))
                .when(scanRepositorySpy)
                .insertIdempotencyRecord(anyLong(), anyString(), anyString(), anyString(), anyLong(), anyLong(), anyString());

        var r4 = postConfirm(token101, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "snapId": 778,
                  "sourceType": "RECEIPT_SCAN",
                  "title": "Rollback Existing Snap",
                  "amount": 50000.00,
                  "transactionDate": "2026-04-15T13:00:00",
                  "categoryId": 11,
                  "walletId": 1001
                }
                """.formatted(UUID.randomUUID()));
        assertEquals(500, r4.statusCode());
        Mockito.reset(scanRepositorySpy, walletServiceSpy);

        var snap778AfterRollback = jdbc.queryForMap("SELECT status, confirmed_at, client_uuid FROM snaps WHERE snap_id = 778");
        assertEquals("PENDING", snap778AfterRollback.get("status"), "Existing Snap must roll back to PENDING");
        assertNull(snap778AfterRollback.get("confirmed_at"), "Existing Snap confirmed_at must remain NULL after rollback");
        assertNull(snap778AfterRollback.get("client_uuid"), "Existing Snap client_uuid must roll back to NULL");
        assertEquals(0, count("transactions", 101L));
        assertEquals(0, count("smart_snap_transaction_links", 101L));
        assertEquals(0, count("transaction_wallet_assignments", 101L));
        assertEquals(0, count("smart_snap_scan_confirm_idempotency", 101L));

        // Wallet balance untouched after all 4 rolled-back failures
        var balance = getJson(token101, "/api/v1/finance/wallets/1001/balance");
        assertEquals(500000L, objectMapper.readTree(balance.body()).get("currentBalance").asLong());
    }

    // ==================== GROUP C: IDEMPOTENCY, CONCURRENCY & SOFT-DELETE REPLAY ====================

    @Test
    void groupC_idempotencyReplayPayloadMismatchDraftConflictConcurrencyRestartAndSoftDelete() throws Exception {
        String token101 = bearer(101L);
        String idemKey = UUID.randomUUID().toString();
        String clientUuid = UUID.randomUUID().toString();
        String body = """
                {
                  "clientUuid": "%s",
                  "sourceType": "RECEIPT_SCAN",
                  "title": "Pho Thin",
                  "amount": 65000.00,
                  "transactionDate": "2026-04-15T12:15:00",
                  "categoryId": 11,
                  "walletId": 1001,
                  "merchantName": "Pho Thin"
                }
                """.formatted(clientUuid);

        // 1. First request -> 201 Created
        var first = postConfirm(token101, idemKey, body);
        assertEquals(201, first.statusCode(), first.body());
        assertEquals("false", first.headers().firstValue("Idempotency-Replayed").orElse(""));
        JsonNode firstJson = objectMapper.readTree(first.body());
        long txId = firstJson.get("transactionId").asLong();
        long snapId = firstJson.get("snapId").asLong();

        String fingerprint = jdbc.queryForObject(
                "SELECT request_fingerprint FROM smart_snap_scan_confirm_idempotency WHERE user_id = 101 AND transaction_id = ?",
                String.class, txId);
        var lookup = getCommit(token101, clientUuid, idemKey, fingerprint);
        assertEquals(200, lookup.statusCode(), lookup.body());
        assertEquals("no-store", lookup.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(txId, objectMapper.readTree(lookup.body()).get("transactionId").asLong());
        var foreignLookup = getCommit(bearer(202L), clientUuid, idemKey, fingerprint);
        assertEquals(404, foreignLookup.statusCode());
        assertFalse(foreignLookup.body().contains(clientUuid));
        assertEquals(409, getCommit(token101, clientUuid, idemKey, "0".repeat(64)).statusCode());
        assertEquals(404, getCommit(token101, UUID.randomUUID().toString(), idemKey, fingerprint).statusCode());
        assertEquals(1, count("transactions", 101L));
        assertEquals(1, count("smart_snap_scan_confirm_idempotency", 101L));
        QaDataSourceConfiguration.storageUnavailable = true;
        try {
            var storageError = getCommit(token101, clientUuid, idemKey, fingerprint);
            assertEquals(503, storageError.statusCode(), storageError.body());
            assertEquals("SCAN_TRANSACTION_STORAGE_UNAVAILABLE",
                    objectMapper.readTree(storageError.body()).get("errorCode").asString());
        } finally {
            QaDataSourceConfiguration.storageUnavailable = false;
        }

        // 2. Identical replay -> 200 OK, exact same transactionId & snapId, no duplicate rows
        var replay = postConfirm(token101, idemKey, body);
        assertEquals(200, replay.statusCode(), replay.body());
        assertEquals("true", replay.headers().firstValue("Idempotency-Replayed").orElse(""));
        assertEquals(first.body(), replay.body());
        assertEquals(1, count("transactions", 101L));
        assertEquals(1, count("snaps", 101L));
        assertEquals(1, count("smart_snap_transaction_links", 101L));

        // 3. Same key with changed amount -> 409 IDEMPOTENCY_PAYLOAD_MISMATCH
        var diffAmount = postConfirm(token101, idemKey, body.replace("65000.00", "70000.00"));
        assertEquals(409, diffAmount.statusCode());
        assertEquals("IDEMPOTENCY_PAYLOAD_MISMATCH", objectMapper.readTree(diffAmount.body()).get("errorCode").asString());

        // 4. Same key with changed category/wallet -> 409 IDEMPOTENCY_PAYLOAD_MISMATCH
        var diffCat = postConfirm(token101, idemKey, body.replace("\"categoryId\": 11", "\"categoryId\": 10"));
        assertEquals(409, diffCat.statusCode());
        assertEquals("IDEMPOTENCY_PAYLOAD_MISMATCH", objectMapper.readTree(diffCat.body()).get("errorCode").asString());

        var diffWallet = postConfirm(token101, idemKey, body.replace("\"walletId\": 1001", "\"walletId\": 1002"));
        assertEquals(409, diffWallet.statusCode());
        assertEquals("IDEMPOTENCY_PAYLOAD_MISMATCH", objectMapper.readTree(diffWallet.body()).get("errorCode").asString());

        // 5. Same clientUuid with DIFFERENT Idempotency-Key -> 409 SCAN_DRAFT_ALREADY_CONFIRMED
        var sameDraftNewKey = postConfirm(token101, UUID.randomUUID().toString(), body);
        assertEquals(409, sameDraftNewKey.statusCode());
        assertEquals("SCAN_DRAFT_ALREADY_CONFIRMED", objectMapper.readTree(sameDraftNewKey.body()).get("errorCode").asString());

        // 6. Same snapId with DIFFERENT clientUuid and DIFFERENT Idempotency-Key -> 409 SNAP_ALREADY_CONFIRMED
        var sameSnapNewKey = postConfirm(token101, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "snapId": %d,
                  "sourceType": "RECEIPT_SCAN",
                  "title": "Pho Thin",
                  "amount": 65000.00,
                  "transactionDate": "2026-04-15T12:15:00",
                  "categoryId": 11,
                  "walletId": 1001
                }
                """.formatted(UUID.randomUUID(), snapId));
        assertEquals(409, sameSnapNewKey.statusCode());
        assertEquals("SNAP_ALREADY_CONFIRMED", objectMapper.readTree(sameSnapNewKey.body()).get("errorCode").asString());

        // 7. Replay after service reconstruction (zero in-memory state)
        var freshService = new SmartSnapScanTransactionService(
                new SmartSnapScanTransactionRepository(jdbc),
                transactionRepository,
                walletServiceSpy,
                new SmartSnapScanTransactionProperties(true),
                objectMapper
        );
        var reconstructedReplay = freshService.confirmScanTransaction(
                101L,
                List.of(idemKey),
                new ConfirmScanTransactionRequest(
                        clientUuid, null, "RECEIPT_SCAN", "Pho Thin",
                        new BigDecimal("65000.00"), LocalDateTime.of(2026, 4, 15, 12, 15, 0),
                        11L, 1001L, "Pho Thin", null
                )
        );
        assertTrue(reconstructedReplay.replayed());
        assertEquals(first.body(), reconstructedReplay.responseJson());

        // 8. Soft delete transaction via existing DELETE /api/transactions/{id}, then replay -> does NOT resurrect or duplicate
        var delResp = deleteRequest(token101, "/api/transactions/" + txId);
        assertEquals(204, delResp.statusCode());
        assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM transactions WHERE transaction_id = ?", Object.class, txId));

        var unavailable = getCommit(token101, clientUuid, idemKey, fingerprint);
        assertEquals(410, unavailable.statusCode());
        assertEquals("COMMITTED_TRANSACTION_UNAVAILABLE",
                objectMapper.readTree(unavailable.body()).get("errorCode").asString());

        var replayAfterDelete = postConfirm(token101, idemKey, body);
        assertEquals(200, replayAfterDelete.statusCode());
        assertEquals("true", replayAfterDelete.headers().firstValue("Idempotency-Replayed").orElse(""));
        assertEquals(txId, objectMapper.readTree(replayAfterDelete.body()).get("transactionId").asLong());
        assertEquals(1, count("transactions", 101L));
        assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM transactions WHERE transaction_id = ?", Object.class, txId));

        // 9. Concurrent duplicate requests (8 threads racing on same Idempotency-Key + clientUuid)
        String concurrentKey = UUID.randomUUID().toString();
        String concurrentClientUuid = UUID.randomUUID().toString();
        String concurrentBody = validPayloadJson(concurrentClientUuid, 1002L);
        int threads = 8;
        var startLatch = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<HttpResponse<String>>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tasks.add(() -> {
                    assertTrue(startLatch.await(10, TimeUnit.SECONDS));
                    return postConfirm(token101, concurrentKey, concurrentBody);
                });
            }
            var futures = tasks.stream().map(pool::submit).toList();
            startLatch.countDown();

            int createdCount = 0;
            int replayedCount = 0;
            Long uniqueTxId = null;
            for (var f : futures) {
                var resp = f.get(30, TimeUnit.SECONDS);
                assertTrue(Set.of(200, 201).contains(resp.statusCode()),
                        "Unexpected status " + resp.statusCode() + ": " + resp.body());
                if (resp.statusCode() == 201) {
                    createdCount++;
                } else {
                    replayedCount++;
                }
                long returnedId = objectMapper.readTree(resp.body()).get("transactionId").asLong();
                if (uniqueTxId == null) {
                    uniqueTxId = returnedId;
                } else {
                    assertEquals(uniqueTxId.longValue(), returnedId);
                }
            }
            assertEquals(1, createdCount, "Exactly one thread must create the transaction");
            assertEquals(threads - 1, replayedCount, "All other concurrent threads must replay cleanly");
        } finally {
            pool.shutdownNow();
        }
        // Wallet 1002 deducted exactly once by 50,000 (1,000,000 -> 950,000)
        var bal1002 = objectMapper.readTree(getJson(token101, "/api/v1/finance/wallets/1002/balance").body());
        assertEquals(950000L, bal1002.get("currentBalance").asLong());
        assertEquals(1L, bal1002.get("assignedTransactionCount").asLong());
    }

    // ==================== GROUP D: SECURITY, OWNERSHIP & VALIDATION ====================

    @Test
    void groupD_enforcesAuthOwnershipValidationUnknownFieldsAndCompositeForeignKeys() throws Exception {
        String token101 = bearer(101L);
        String token303 = bearer(303L);

        // 1. Unauthenticated request -> 401
        var unauth = postConfirm(null, UUID.randomUUID().toString(), validPayloadJson(UUID.randomUUID().toString(), 1001L));
        assertEquals(401, unauth.statusCode());

        // 2. Locked/ineligible account -> 403 ACCOUNT_INELIGIBLE
        var locked = postConfirm(token303, UUID.randomUUID().toString(), validPayloadJson(UUID.randomUUID().toString(), null));
        assertEquals(403, locked.statusCode());
        assertEquals("ACCOUNT_INELIGIBLE", objectMapper.readTree(locked.body()).get("errorCode").asString());

        // 3. Cross-account Snap reference -> 404 SNAP_NOT_FOUND
        jdbc.update("INSERT INTO snaps(snap_id, user_id, scan_type) VALUES (888, 202, 'RECEIPT')");
        var crossSnap = postConfirm(token101, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "snapId": 888,
                  "sourceType": "RECEIPT_SCAN",
                  "title": "Attempt Cross Snap",
                  "amount": 25000,
                  "transactionDate": "2026-04-15T14:00:00",
                  "categoryId": 11
                }
                """.formatted(UUID.randomUUID()));
        assertEquals(404, crossSnap.statusCode());
        assertEquals("SNAP_NOT_FOUND", objectMapper.readTree(crossSnap.body()).get("errorCode").asString());

        // 3b. User-owned DELETED Snap cannot be reused -> 409 SNAP_DELETED
        jdbc.update("INSERT INTO snaps(snap_id, user_id, scan_type, status) VALUES (889, 101, 'RECEIPT', 'DELETED')");
        var deletedSnapResp = postConfirm(token101, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "snapId": 889,
                  "sourceType": "RECEIPT_SCAN",
                  "title": "Attempt Deleted Snap",
                  "amount": 25000,
                  "transactionDate": "2026-04-15T14:00:00",
                  "categoryId": 11
                }
                """.formatted(UUID.randomUUID()));
        assertEquals(409, deletedSnapResp.statusCode());
        assertEquals("SNAP_DELETED", objectMapper.readTree(deletedSnapResp.body()).get("errorCode").asString());
        assertEquals("DELETED", jdbc.queryForObject("SELECT status FROM snaps WHERE snap_id = 889", String.class));
        assertNull(jdbc.queryForObject("SELECT confirmed_at FROM snaps WHERE snap_id = 889", Object.class));
        assertEquals(0, count("transactions", 101L));

        // 3c. Cross-account DELETED Snap -> 404 SNAP_NOT_FOUND (no status leakage across accounts)
        jdbc.update("INSERT INTO snaps(snap_id, user_id, scan_type, status) VALUES (890, 202, 'PRODUCT', 'DELETED')");
        var crossDeletedSnapResp = postConfirm(token101, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "snapId": 890,
                  "sourceType": "PRODUCT_SCAN",
                  "title": "Attempt Cross Deleted Snap",
                  "amount": 25000,
                  "transactionDate": "2026-04-15T14:00:00",
                  "categoryId": 11
                }
                """.formatted(UUID.randomUUID()));
        assertEquals(404, crossDeletedSnapResp.statusCode());
        assertEquals("SNAP_NOT_FOUND", objectMapper.readTree(crossDeletedSnapResp.body()).get("errorCode").asString());
        assertEquals("DELETED", jdbc.queryForObject("SELECT status FROM snaps WHERE snap_id = 890", String.class));

        // 4. Cross-account wallet -> 404 WALLET_NOT_FOUND
        var crossWallet = postConfirm(token101, UUID.randomUUID().toString(), validPayloadJson(UUID.randomUUID().toString(), 2001L));
        assertEquals(404, crossWallet.statusCode());
        assertEquals("WALLET_NOT_FOUND", objectMapper.readTree(crossWallet.body()).get("errorCode").asString());

        // 5. Archived wallet -> 409 WALLET_ARCHIVED (never falls back to default wallet 1001)
        var archivedWallet = postConfirm(token101, UUID.randomUUID().toString(), validPayloadJson(UUID.randomUUID().toString(), 1003L));
        assertEquals(409, archivedWallet.statusCode());
        assertEquals("WALLET_ARCHIVED", objectMapper.readTree(archivedWallet.body()).get("errorCode").asString());

        // 6. Cross-account category -> 404 CATEGORY_NOT_FOUND
        var crossCat = postConfirm(token101, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "sourceType": "RECEIPT_SCAN",
                  "title": "Other Cat",
                  "amount": 25000,
                  "transactionDate": "2026-04-15T14:00:00",
                  "categoryId": 12
                }
                """.formatted(UUID.randomUUID()));
        assertEquals(404, crossCat.statusCode());
        assertEquals("CATEGORY_NOT_FOUND", objectMapper.readTree(crossCat.body()).get("errorCode").asString());

        // 7. Inactive category -> 403 CATEGORY_INACTIVE
        var inactiveCat = postConfirm(token101, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "sourceType": "RECEIPT_SCAN",
                  "title": "Inactive Cat",
                  "amount": 25000,
                  "transactionDate": "2026-04-15T14:00:00",
                  "categoryId": 13
                }
                """.formatted(UUID.randomUUID()));
        assertEquals(403, inactiveCat.statusCode());
        assertEquals("CATEGORY_INACTIVE", objectMapper.readTree(inactiveCat.body()).get("errorCode").asString());

        // 8. INCOME category -> 400 CATEGORY_TYPE_MISMATCH
        var incomeCat = postConfirm(token101, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "sourceType": "RECEIPT_SCAN",
                  "title": "Income Cat",
                  "amount": 25000,
                  "transactionDate": "2026-04-15T14:00:00",
                  "categoryId": 14
                }
                """.formatted(UUID.randomUUID()));
        assertEquals(400, incomeCat.statusCode());
        assertEquals("CATEGORY_TYPE_MISMATCH", objectMapper.readTree(incomeCat.body()).get("errorCode").asString());

        // 9. MANUAL sourceType rejected -> 400 INVALID_SOURCE_TYPE
        var manualReject = postConfirm(token101, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "sourceType": "MANUAL",
                  "title": "Manual Attempt",
                  "amount": 25000,
                  "transactionDate": "2026-04-15T14:00:00",
                  "categoryId": 11
                }
                """.formatted(UUID.randomUUID()));
        assertEquals(400, manualReject.statusCode());
        assertEquals("INVALID_SOURCE_TYPE", objectMapper.readTree(manualReject.body()).get("errorCode").asString());

        // 10. Unknown / unsupported fields (userId, transactionType, imageUrl, items) rejected -> 400
        for (String extraField : List.of(
                "\"userId\": 202,",
                "\"transactionType\": \"INCOME\",",
                "\"imageUrl\": \"https://fake.example/img.jpg\",",
                "\"items\": [{\"name\": \"Coffee\", \"price\": 25000}],"
        )) {
            var badFieldResp = postConfirm(token101, UUID.randomUUID().toString(), """
                    {
                      %s
                      "clientUuid": "%s",
                      "sourceType": "RECEIPT_SCAN",
                      "title": "Extra Field",
                      "amount": 25000,
                      "transactionDate": "2026-04-15T14:00:00",
                      "categoryId": 11
                    }
                    """.formatted(extraField, UUID.randomUUID()));
            assertEquals(400, badFieldResp.statusCode(), "Expected 400 for " + extraField + ": " + badFieldResp.body());
            assertEquals("INVALID_SCAN_TRANSACTION_REQUEST", objectMapper.readTree(badFieldResp.body()).get("errorCode").asString());
        }

        // 11. Direct MariaDB STRICT_TRANS_TABLES & composite FK enforcement
        // Under STRICT_TRANS_TABLES, passing unmapped enum value ('RECEIPT_SCAN') or NULL for scan_type MUST fail
        DataAccessException unmappedScanTypeEx = assertThrows(DataAccessException.class, () ->
                jdbc.update("INSERT INTO snaps(user_id, scan_type) VALUES (101, 'RECEIPT_SCAN')"));
        assertEquals(1265, extractSqlErrorCode(unmappedScanTypeEx));
        DataAccessException nullScanTypeEx = assertThrows(DataAccessException.class, () ->
                jdbc.update("INSERT INTO snaps(user_id, scan_type) VALUES (101, NULL)"));
        assertEquals(1048, extractSqlErrorCode(nullScanTypeEx));

        jdbc.update("INSERT INTO snaps(snap_id, user_id, scan_type) VALUES (901, 101, 'RECEIPT')");
        jdbc.update("""
                INSERT INTO transactions(transaction_id, user_id, category_id, source_snap_id, transaction_type,
                    title, amount, transaction_date, source_type)
                VALUES (9001, 101, 11, 901, 'EXPENSE', 'Valid Tx', 10000.00, '2026-04-15 10:00:00', 'RECEIPT_SCAN')
                """);
        // User 101's tx (9001) cannot link to User 202's snap (888)
        DataAccessException fkSnapEx = assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO smart_snap_transaction_links(snap_id, transaction_id, user_id, client_uuid, source_type, confirmed_at)
                VALUES (888, 9001, 101, ?, 'RECEIPT_SCAN', UTC_TIMESTAMP())
                """, UUID.randomUUID().toString()));
        assertEquals(1452, extractSqlErrorCode(fkSnapEx));

        // User 202 cannot insert an idempotency row pointing to User 101's transaction (9001)
        DataAccessException fkIdemEx = assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO smart_snap_scan_confirm_idempotency
                    (user_id, idempotency_key, client_uuid, fingerprint_version, request_fingerprint,
                     snap_id, transaction_id, response_status, response_body, completed_at)
                VALUES (202, ?, ?, 1, ?, 888, 9001, 201, '{}', UTC_TIMESTAMP())
                """, UUID.randomUUID().toString(), UUID.randomUUID().toString(), "a".repeat(64)));
        assertEquals(1452, extractSqlErrorCode(fkIdemEx));
    }

    // ==================== GROUP E: COMPATIBILITY, ACCOUNT PURGE & FEATURE DISABLED ====================

    @Test
    void groupE_manualFlowReadFlowAccountDeletionAndDisabledFlagWithAbsentSchema() throws Exception {
        String token101 = bearer(101L);

        // 1. Existing MANUAL transaction creation & update flow remains intact
        var manualCreate = postJson(token101, "/api/transactions", """
                {
                  "transactionType": "EXPENSE",
                  "title": "Manual Bus Ticket",
                  "amount": 15000.00,
                  "transactionDate": "2026-04-15T08:00:00",
                  "categoryId": 11,
                  "note": "Manual entry"
                }
                """);
        assertEquals(201, manualCreate.statusCode(), manualCreate.body());
        long manualTxId = objectMapper.readTree(manualCreate.body()).get("transactionId").asLong();
        assertEquals("MANUAL", objectMapper.readTree(manualCreate.body()).get("sourceType").asString());

        // 2. Confirm a scan transaction and verify GET /api/transactions & GET /api/transactions/{id} read it properly
        var scanCreate = postConfirm(token101, UUID.randomUUID().toString(), validPayloadJson(UUID.randomUUID().toString(), 1001L));
        assertEquals(201, scanCreate.statusCode(), scanCreate.body());
        long scanTxId = objectMapper.readTree(scanCreate.body()).get("transactionId").asLong();

        var getSingle = getJson(token101, "/api/transactions/" + scanTxId);
        assertEquals(200, getSingle.statusCode());
        JsonNode singleTx = objectMapper.readTree(getSingle.body());
        assertEquals("RECEIPT_SCAN", singleTx.get("sourceType").asString());
        assertEquals("QA Merchant", singleTx.get("merchantName").asString());

        var getList = getJson(token101, "/api/transactions");
        assertEquals(200, getList.statusCode());
        assertEquals(2, objectMapper.readTree(getList.body()).size());

        // 3. Existing PUT /api/transactions/{id} still rejects non-MANUAL scan transactions (400) while allowing MANUAL updates
        var putScan = putJson(token101, "/api/transactions/" + scanTxId, """
                {
                  "transactionType": "EXPENSE",
                  "title": "Try Edit Scan",
                  "amount": 50000.00,
                  "transactionDate": "2026-04-15T09:00:00",
                  "categoryId": 11
                }
                """);
        assertEquals(400, putScan.statusCode());

        var putManual = putJson(token101, "/api/transactions/" + manualTxId, """
                {
                  "transactionType": "EXPENSE",
                  "title": "Updated Manual Bus",
                  "amount": 16000.00,
                  "transactionDate": "2026-04-15T08:00:00",
                  "categoryId": 11
                }
                """);
        assertEquals(200, putManual.statusCode());

        // 4. Account deletion & privacy purge:
        //    (a) User 202 with unassigned scan transaction cascades directly on DELETE FROM users
        String token202 = bearer(202L);
        var u202Scan = postConfirm(token202, UUID.randomUUID().toString(), """
                {
                  "clientUuid": "%s",
                  "sourceType": "PRODUCT_SCAN",
                  "title": "User202 Unassigned Scan",
                  "amount": 40000.00,
                  "transactionDate": "2026-04-15T15:00:00",
                  "categoryId": 12,
                  "walletId": null
                }
                """.formatted(UUID.randomUUID()));
        assertEquals(201, u202Scan.statusCode());
        jdbc.update("DELETE FROM users WHERE user_id = 202");
        assertZeroScanArtifactsForUser(202L);

        //    (b) User 101 with wallet-assigned scan transaction: clear RESTRICT wallet assignments first, then DELETE FROM users
        jdbc.update("DELETE FROM transaction_wallet_assignments WHERE user_id = 101");
        jdbc.update("DELETE FROM users WHERE user_id = 101");
        assertZeroScanArtifactsForUser(101L);

        // 5. Feature disabled with SS-02P schema completely absent: drop SS-02P schema via down.sql.proposed,
        //    boot child app with enabled=false, verify 503 on scan endpoint + 201 on MANUAL, then restore UP DDL.
        Path upFile = resolveMigration("docs/migrations/smart-snap-tx-link/smart-snap-tx-link.up.sql.proposed");
        Path downFile = resolveMigration("docs/migrations/smart-snap-tx-link/smart-snap-tx-link.down.sql.proposed");
        try (Connection conn = connectStrictQa()) {
            executeCommentedDdlFile(conn, downFile);
            assertEquals(0, countSs02pTables(conn));
            assertEquals(0, countSnapsAdditiveColumns(conn));
            assertEquals(10, countAllSnapsColumns(conn));
            try (var st = conn.createStatement()) {
                st.execute("""
                        INSERT INTO users(user_id, full_name, email, password_hash, auth_provider, account_status)
                        VALUES (404, 'QA Disabled User', 'disabled404@example.com', '$2a$04$dummyhashdummyhashdummyhashdummyhashdummyhashdummyha', 'LOCAL', 'ACTIVE')
                        """);
                st.execute("""
                        INSERT INTO categories(category_id, user_id, name, type, is_default, is_active)
                        VALUES (41, 404, 'Expense', 'EXPENSE', 1, 1)
                        """);
            }
        }

        try (var childCtx = new SpringApplicationBuilder(MoneylensBackendApplication.class, QaDataSourceConfiguration.class)
                .web(WebApplicationType.SERVLET)
                .run(
                        "--server.port=0",
                        "--spring.main.allow-bean-definition-overriding=true",
                        "--spring.sql.init.mode=never",
                        "--moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                        "--moneylens.jwt.issuer=moneylens-qa-disabled",
                        "--moneylens.transactions.idempotency.enabled=false",
                        "--moneylens.smartsnap.credits.enabled=false",
                        "--moneylens.smartsnap.scan-transactions.enabled=false"
                )) {
            int childPort = ((WebServerApplicationContext) childCtx).getWebServer().getPort();
            JwtEncoder childEncoder = childCtx.getBean(JwtEncoder.class);
            String childToken = mintJwt(childEncoder, "moneylens-qa-disabled", 404L);

            // Scan confirmation returns 503 SMART_SNAP_SCAN_TX_DISABLED without touching absent tables
            var disabledResp = sendRequest("POST", "http://127.0.0.1:" + childPort + "/api/v1/smart-snap/confirm-scan-transaction",
                    childToken, UUID.randomUUID().toString(), """
                    {
                      "clientUuid": "%s",
                      "sourceType": "RECEIPT_SCAN",
                      "title": "Disabled Scan",
                      "amount": 50000.00,
                      "transactionDate": "2026-04-15T13:00:00",
                      "categoryId": 41,
                      "walletId": null
                    }
                    """.formatted(UUID.randomUUID()));
            assertEquals(503, disabledResp.statusCode(), disabledResp.body());
            assertEquals("SMART_SNAP_SCAN_TX_DISABLED", objectMapper.readTree(disabledResp.body()).get("errorCode").asString());

            var schemaError = getCommitAt(childPort, childToken, UUID.randomUUID().toString(),
                    UUID.randomUUID().toString(), "0".repeat(64));
            assertEquals(500, schemaError.statusCode(), schemaError.body());
            assertEquals("SCAN_TRANSACTION_INTERNAL_ERROR",
                    objectMapper.readTree(schemaError.body()).get("errorCode").asString());

            // Existing MANUAL transaction creation still works cleanly with SS-02P schema absent
            var manualOnChild = sendRequest("POST", "http://127.0.0.1:" + childPort + "/api/transactions",
                    childToken, null, """
                    {
                      "transactionType": "EXPENSE",
                      "title": "Child Manual Tx",
                      "amount": 20000.00,
                      "transactionDate": "2026-04-15T10:00:00",
                      "categoryId": 41
                    }
                    """);
            assertEquals(201, manualOnChild.statusCode(), manualOnChild.body());
        } finally {
            try (Connection conn = connectStrictQa()) {
                if (countSs02pTables(conn) == 0) {
                    executeCommentedDdlFile(conn, upFile);
                }
            }
        }
    }

    // ==================== HELPERS ====================

    private HttpResponse<String> getCommit(String token, String uuid, String key, String fingerprint) throws Exception {
        return getCommitAt(port, token, uuid, key, fingerprint);
    }

    private HttpResponse<String> getCommitAt(int serverPort, String token, String uuid, String key, String fingerprint)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create(
                "http://127.0.0.1:" + serverPort + "/api/v1/smart-snap/scan-transaction-commits/" + uuid))
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", key)
                .header("Smart-Snap-Request-Fingerprint", fingerprint)
                .GET().build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void assertZeroScanArtifactsForUser(long userId) {
        assertEquals(0, count("snaps", userId), "Expected 0 snaps for user " + userId);
        assertEquals(0, count("transactions", userId), "Expected 0 transactions for user " + userId);
        assertEquals(0, count("smart_snap_transaction_links", userId), "Expected 0 links for user " + userId);
        assertEquals(0, count("transaction_wallet_assignments", userId), "Expected 0 wallet assignments for user " + userId);
        assertEquals(0, count("smart_snap_scan_confirm_idempotency", userId), "Expected 0 idempotency rows for user " + userId);
    }

    private int count(String table, long userId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE user_id = ?", Integer.class, userId);
        return n == null ? 0 : n;
    }

    private static String validPayloadJson(String clientUuid, Long walletId) {
        String walletPart = walletId == null ? "null" : walletId.toString();
        return """
                {
                  "clientUuid": "%s",
                  "sourceType": "RECEIPT_SCAN",
                  "title": "QA Receipt Expense",
                  "amount": 50000.00,
                  "transactionDate": "2026-04-15T13:00:00",
                  "categoryId": 11,
                  "walletId": %s,
                  "merchantName": "QA Merchant",
                  "note": "QA Note"
                }
                """.formatted(clientUuid, walletPart);
    }

    private HttpResponse<String> postConfirm(String token, String idempotencyKey, String body) throws Exception {
        return sendRequest("POST", baseUrl("/api/v1/smart-snap/confirm-scan-transaction"), token, idempotencyKey, body);
    }

    private HttpResponse<String> postJson(String token, String path, String body) throws Exception {
        return sendRequest("POST", baseUrl(path), token, null, body);
    }

    private HttpResponse<String> putJson(String token, String path, String body) throws Exception {
        return sendRequest("PUT", baseUrl(path), token, null, body);
    }

    private HttpResponse<String> getJson(String token, String path) throws Exception {
        return sendRequest("GET", baseUrl(path), token, null, null);
    }

    private HttpResponse<String> deleteRequest(String token, String path) throws Exception {
        return sendRequest("DELETE", baseUrl(path), token, null, null);
    }

    private HttpResponse<String> sendRequest(String method, String url, String token, String idemKey, String body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(url));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (idemKey != null) {
            builder.header("Idempotency-Key", idemKey);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(body));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String baseUrl(String path) {
        return "http://127.0.0.1:" + port + path;
    }

    private String bearer(long userId) {
        return mintJwt(jwtEncoder, "moneylens-qa", userId);
    }

    private static String mintJwt(JwtEncoder encoder, String issuer, long userId) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(Long.toString(userId))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(3600))
                .build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private static int extractSqlErrorCode(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof SQLException sqlEx && sqlEx.getErrorCode() != 0) {
                return sqlEx.getErrorCode();
            }
            cur = cur.getCause();
        }
        return -1;
    }

    private static int countSs02pTables(Connection conn) throws SQLException {
        try (var st = conn.createStatement(); var rs = st.executeQuery("""
                SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME IN ('smart_snap_transaction_links', 'smart_snap_scan_confirm_idempotency')
                """)) {
            assertTrue(rs.next());
            return rs.getInt(1);
        }
    }

    private static int countSnapsAdditiveColumns(Connection conn) throws SQLException {
        try (var st = conn.createStatement(); var rs = st.executeQuery("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'snaps'
                  AND COLUMN_NAME IN ('client_uuid', 'image_storage_mode')
                """)) {
            assertTrue(rs.next());
            return rs.getInt(1);
        }
    }

    private static int countAllSnapsColumns(Connection conn) throws SQLException {
        try (var st = conn.createStatement(); var rs = st.executeQuery("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'snaps'
                """)) {
            assertTrue(rs.next());
            return rs.getInt(1);
        }
    }

    private static boolean hasColumn(Connection conn, String table, String column) throws SQLException {
        try (var ps = conn.prepareStatement("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = ?
                  AND COLUMN_NAME = ?
                """)) {
            ps.setString(1, table);
            ps.setString(2, column);
            try (var rs = ps.executeQuery()) {
                assertTrue(rs.next());
                return rs.getInt(1) > 0;
            }
        }
    }

    private static Path resolveMigration(String backendRelativePath) {
        Path direct = Path.of(backendRelativePath);
        if (Files.isRegularFile(direct)) {
            return direct;
        }
        Path fromRoot = Path.of("backend").resolve(backendRelativePath);
        if (Files.isRegularFile(fromRoot)) {
            return fromRoot;
        }
        throw new IllegalStateException("Cannot locate migration file: " + backendRelativePath);
    }

    private static void executeCommentedDdlFile(Connection conn, Path path) throws Exception {
        String raw = Files.readString(path);
        int start = raw.indexOf("/*");
        int end = raw.lastIndexOf("*/");
        assertTrue(start >= 0 && end > start, "Expected commented SQL block in " + path);
        executeSqlBlock(conn, raw.substring(start + 2, end).trim());
    }

    private static void executeSqlBlock(Connection conn, String sqlBlock) throws SQLException {
        String cleaned = sqlBlock.lines()
                .filter(line -> !line.stripLeading().startsWith("--"))
                .reduce((a, b) -> a + "\n" + b)
                .orElse("");
        try (var st = conn.createStatement()) {
            for (String stmt : cleaned.split(";")) {
                String trimmed = stmt.strip();
                if (!trimmed.isEmpty()) {
                    st.execute(trimmed);
                }
            }
        }
    }
}
