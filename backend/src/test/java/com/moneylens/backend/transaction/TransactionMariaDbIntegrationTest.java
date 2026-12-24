package com.moneylens.backend.transaction;

import com.moneylens.backend.qa.QaMariaDbSupport;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.*;
import java.sql.*;
import java.time.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Opt in (PowerShell): mvnw.cmd -B "-Dmoneylens.mariadb.qa=true" compile test
 * No outer test transaction: HTTP requests must commit/rollback through the real service proxy.
 * No host volumes and no application datasource credentials/URL are used.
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
@Import(TransactionMariaDbIntegrationTest.QaDataSourceConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TransactionMariaDbIntegrationTest {
    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    @Container
    static final MariaDBContainer DATABASE = new MariaDBContainer(com.moneylens.backend.qa.QaMariaDbSupport.IMAGE)
            .withCommand("--sql-mode=" + com.moneylens.backend.qa.QaMariaDbSupport.SQL_MODE)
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
                    return com.moneylens.backend.qa.QaMariaDbSupport.connect(DATABASE, QA_DATABASE);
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
    @MockitoSpyBean private TransactionRepository repository;
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();
    private static final LocalDateTime DATE = LocalDateTime.of(2026, 11, 21, 8, 30);

    @BeforeAll
    static void initialize(@Autowired DataSource source, @Autowired TransactionService service) throws Exception {
        // getConnection validates the actual metadata URL and schema BEFORE the first CREATE/INSERT.
        try (var connection = source.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertFalse("moneylens_db".equals(connection.getCatalog()));
        }
        assertTrue(AopUtils.isAopProxy(service), "Production transaction advice must be active");
        new ResourceDatabasePopulator(new ClassPathResource("qa/mariadb-schema.sql")).execute(source);
        try (var connection = source.getConnection()) {
            QaMariaDbSupport.applyTransactionItemsMigration(connection);
        }
    }

    @Test
    void createsReadsEditsAndDeletesItemsWithOwnerScope() throws Exception {
        String body = """
                {"transactionType":"EXPENSE","title":"QA items","amount":150.00,
                 "transactionDate":"2026-11-21T08:30:00","items":[
                   {"itemName":"Táo","unit":"kg","quantity":0.500,"unitPrice":300.00},
                   {"itemName":"Túi","quantity":1}
                 ]}
                """;
        assertEquals(401, request("POST", body, null).statusCode());
        assertEquals(400, request("POST", body.replace("0.500", "0.000"), jwt(101)).statusCode());
        long id = create(body, 101);
        String path = "/api/transactions/" + id;
        var detail = json.readTree(request("GET", path, null, jwt(101)).body());
        assertEquals(2, detail.get("items").size());
        assertEquals(0, new BigDecimal("0.500").compareTo(detail.at("/items/0/quantity").decimalValue()));
        assertEquals(150, detail.at("/items/0/lineTotal").asInt());
        assertTrue(detail.at("/items/1/unitPrice").isNull());
        assertEquals(404, request("GET", path, null, jwt(202)).statusCode());
        assertEquals(200, request("PUT", path, payload("EXPENSE", "QA edited", "160.00", null), jwt(101)).statusCode());
        assertEquals(2, json.readTree(request("GET", path, null, jwt(101)).body()).get("items").size());
        assertEquals(204, request("DELETE", path, null, jwt(101)).statusCode());
        assertEquals(404, request("GET", path, null, jwt(101)).statusCode());
    }

    @BeforeEach
    void verifyIsolation() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertTrue(DATABASE.isRunning());
        }
    }

    @AfterAll static void closeHttpClient() { HTTP.close(); }

    private String jwt(long user) {
        Instant now = Instant.now();
        return encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder().issuer("moneylens-qa").subject(Long.toString(user))
                        .issuedAt(now).expiresAt(now.plusSeconds(600)).build())).getTokenValue();
    }

    private HttpResponse<String> request(String method, String body, String token) throws Exception {
        return request(method, "/api/transactions", body, token);
    }

    private HttpResponse<String> request(String method, String path, String body, String token) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json");
        if (token != null) builder.header("Authorization", "Bearer " + token);
        if ("POST".equals(method)) builder.POST(HttpRequest.BodyPublishers.ofString(body));
        else if ("PUT".equals(method)) builder.PUT(HttpRequest.BodyPublishers.ofString(body));
        else if ("DELETE".equals(method)) builder.DELETE();
        else builder.GET();
        return HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String payload(String type, String title, String amount, Long category) {
        return """
                {"transactionType":"%s","title":"%s","amount":%s,
                 "transactionDate":"2026-11-21T08:30:00","categoryId":%s,"note":"QA only"}
                """.formatted(type, title, amount, category == null ? "null" : category.toString());
    }
    private String title() { return "qa-" + UUID.randomUUID(); }
    private long count() { return jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Long.class); }

    private long create(String body, long user) throws Exception {
        var response = request("POST", body, jwt(user));
        assertEquals(201, response.statusCode());
        return json.readTree(response.body()).get("transactionId").asLong();
    }

    private boolean containsId(String body, long id) throws Exception {
        for (JsonNode row : json.readTree(body)) {
            if (row.get("transactionId").asLong() == id) return true;
        }
        return false;
    }

    @Test void incomeExpenseGeneratedIdsAndCommittedGetReadback() throws Exception {
        long first = create(payload("INCOME", title(), "9999999999999.99", null), 101);
        long second = create(payload("EXPENSE", title(), "35000.50", null), 101);
        assertTrue(first > 0 && second > first);
        var response = request("GET", null, jwt(101));
        assertEquals(200, response.statusCode());
        assertTrue(containsId(response.body(), first));
        assertTrue(containsId(response.body(), second));
        // Independent connection after the HTTP response proves committed persistence.
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement(
                     "SELECT * FROM transactions WHERE transaction_id = ?")) {
            statement.setLong(1, second);
            try (var row = statement.executeQuery()) {
                assertTrue(row.next());
                assertEquals(101, row.getLong("user_id"));
                assertEquals(new BigDecimal("35000.50"), row.getBigDecimal("amount"));
                assertEquals(DATE, row.getObject("transaction_date", LocalDateTime.class));
                assertEquals("MANUAL", row.getString("source_type"));
                assertNull(row.getObject("source_snap_id"));
                assertNull(row.getObject("merchant_name"));
                assertNull(row.getObject("deleted_at"));
            }
        }
        assertEquals(new BigDecimal("9999999999999.99"),
                jdbc.queryForObject("SELECT amount FROM transactions WHERE transaction_id = ?", BigDecimal.class, first));
    }

    @Test void acceptsSharedPersonalAndIncomeCategories() throws Exception {
        for (long category : new long[] { 10, 11, 14 }) {
            String type = category == 14 ? "INCOME" : "EXPENSE";
            long id = create(payload(type, title(), "1.00", category), 101);
            assertEquals(category, jdbc.queryForObject(
                    "SELECT category_id FROM transactions WHERE transaction_id = ?", Long.class, id));
        }
    }

    @Test void rejectsForeignMissingInactiveAndMismatchedCategoriesWithoutRows() throws Exception {
        long before = count();
        long[] categories = { 12, 99999, 13, 14 };
        int[] statuses = { 404, 404, 403, 400 };
        for (int i = 0; i < categories.length; i++) {
            assertEquals(statuses[i], request("POST",
                    payload("EXPENSE", title(), "1.00", categories[i]), jwt(101)).statusCode());
            assertEquals(before, count());
        }
    }

    @Test void jwtOwnershipAndAuthenticationAreEnforcedAgainstRealRows() throws Exception {
        long a = create(payload("EXPENSE", title(), "1.00", null), 101);
        long b = create(payload("INCOME", title(), "2.00", null), 202);
        assertEquals(101L, jdbc.queryForObject("SELECT user_id FROM transactions WHERE transaction_id = ?", Long.class, a));
        assertEquals(202L, jdbc.queryForObject("SELECT user_id FROM transactions WHERE transaction_id = ?", Long.class, b));
        var getA = request("GET", null, jwt(101));
        var getB = request("GET", null, jwt(202));
        assertTrue(containsId(getA.body(), a));
        assertFalse(containsId(getA.body(), b));
        assertTrue(containsId(getB.body(), b));
        assertFalse(containsId(getB.body(), a));
        long before = count();
        assertEquals(401, request("POST", payload("EXPENSE", title(), "1.00", null), null).statusCode());
        assertEquals(401, request("POST", payload("EXPENSE", title(), "1.00", null), "invalid-test-token").statusCode());
        assertEquals(before, count());
    }

    @Test void mariaDbEnforcesUserCategoryAndSnapForeignKeys() {
        long before = count();
        Object[][] badKeys = { { 99999L, null, null }, { 101L, 99999L, null }, { 101L, null, 99999L } };
        for (Object[] keys : badKeys) {
            var failure = assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                    INSERT INTO transactions(user_id,category_id,source_snap_id,transaction_type,title,amount,transaction_date)
                    VALUES (?,?,?,'EXPENSE','QA invalid FK',1.00,'2026-11-21 08:30:00')
                    """, keys));
            assertInstanceOf(SQLException.class, failure.getMostSpecificCause());
            assertEquals(1452, ((SQLException) failure.getMostSpecificCause()).getErrorCode());
            assertEquals(before, count());
        }
    }

    @Test void failureAfterInsertRollsBackActualInnoDbTransaction() throws Exception {
        String marker = title();
        long before = count();
        AtomicBoolean sawUncommittedRow = new AtomicBoolean();
        clearInvocations(repository);
        doAnswer(invocation -> {
            long id = invocation.getArgument(0);
            assertEquals(1L, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM transactions WHERE transaction_id = ?", Long.class, id));
            sawUncommittedRow.set(true);
            throw new IllegalStateException("QA injected failure after INSERT");
        }).when(repository).findCreatedByIdAndUserId(anyLong(), eq(101L));
        try {
            assertEquals(500, request("POST", payload("EXPENSE", marker, "1.00", null), jwt(101)).statusCode());
            assertTrue(sawUncommittedRow.get());
            assertEquals(before, count());
            assertEquals(0L, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM transactions WHERE title = ?", Long.class, marker));
            verify(repository, times(1)).insertManual(eq(101L), any());
        } finally {
            reset(repository);
        }
    }

    @Test void validationFailuresNeverPersistRows() throws Exception {
        long before = count();
        String valid = payload("EXPENSE", title(), "1.00", null);
        for (String amount : new String[] { "0", "-1", "10000000000000.00", "1.001" }) {
            assertEquals(400, request("POST", payload("EXPENSE", title(), amount, null), jwt(101)).statusCode());
        }
        for (String invalid : new String[] {
                payload("EXPENSE", "", "1.00", null),
                payload("EXPENSE", "a".repeat(181), "1.00", null),
                valid.replace("2026-11-21", "2026-02-30"),
                valid.replace("\"note\":\"QA only\"", "\"user_id\":202")
        }) assertEquals(400, request("POST", invalid, jwt(101)).statusCode());
        assertEquals(before, count());
    }

    @Test void flagOffIgnoresEvenInvalidKeyAndKeepsLegacyPost() throws Exception {
        String body=payload("EXPENSE",title(),"1.00",null);
        long before=count();
        for(int i=0;i<2;i++) {
            var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/transactions"))
                .header("Content-Type","application/json").header("Authorization","Bearer "+jwt(101))
                .header("Idempotency-Key","invalid-key")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response=HTTP.send(request,HttpResponse.BodyHandlers.ofString());
            assertEquals(201,response.statusCode());
            assertTrue(response.headers().firstValue("Idempotency-Replayed").isEmpty());
        }
        assertEquals(before+2,count());
        assertEquals(0L,jdbc.queryForObject("""
            SELECT COUNT(*) FROM information_schema.tables
            WHERE table_schema=DATABASE() AND table_name='transaction_idempotency'
            """,Long.class));
    }

    @Test void repeatedPostCurrentlyCreatesDuplicatesDocumentingLostResponseRisk() throws Exception {
        String marker = title();
        String sameRequest = payload("EXPENSE", marker, "1.00", null);
        long first = create(sameRequest, 101);
        // Deliberate second request, not an automatic retry implementation.
        long second = create(sameRequest, 101);
        assertNotEquals(first, second);
        assertEquals(2L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE user_id = ? AND title = ?", Long.class, 101L, marker));
    }

    @Test void getDetailSuccessAndForeignOrDeletedReturns404() throws Exception {
        long id = create(payload("EXPENSE", "Coffee", "45000.00", 11L), 101);
        var getOwn = request("GET", "/api/transactions/" + id, null, jwt(101));
        assertEquals(200, getOwn.statusCode());
        var node = json.readTree(getOwn.body());
        assertEquals(id, node.get("transactionId").asLong());
        assertEquals("Coffee", node.get("title").asText());
        assertEquals("EXPENSE", node.get("transactionType").asText());
        assertEquals(11L, node.get("categoryId").asLong());
        assertEquals(0, new BigDecimal("45000.00").compareTo(new BigDecimal(node.get("amount").asText())));
        assertEquals("MANUAL", node.get("sourceType").asText());

        // Foreign user 202 cannot access
        assertEquals(404, request("GET", "/api/transactions/" + id, null, jwt(202)).statusCode());

        // Soft-delete
        assertEquals(204, request("DELETE", "/api/transactions/" + id, null, jwt(101)).statusCode());

        // Once deleted, GET returns 404 even to owner
        assertEquals(404, request("GET", "/api/transactions/" + id, null, jwt(101)).statusCode());
    }

    @Test void putUpdateManualSuccessAndReadback() throws Exception {
        long id = create(payload("EXPENSE", "Lunch", "35000.00", null), 101);
        String updatePayload = """
                {"transactionType":"EXPENSE","title":"Steak Dinner","amount":150000.00,
                 "transactionDate":"2026-11-21T19:45:00","categoryId":10,"note":"With friends"}
                """;
        var putResponse = request("PUT", "/api/transactions/" + id, updatePayload, jwt(101));
        assertEquals(200, putResponse.statusCode());
        var node = json.readTree(putResponse.body());
        assertEquals(id, node.get("transactionId").asLong());
        assertEquals("Steak Dinner", node.get("title").asText());
        assertEquals(0, new BigDecimal("150000.00").compareTo(new BigDecimal(node.get("amount").asText())));
        assertEquals(10L, node.get("categoryId").asLong());
        assertEquals("With friends", node.get("note").asText());
        assertEquals("2026-11-21T19:45:00", node.get("transactionDate").asText());

        // Verify direct committed DB state
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement("SELECT * FROM transactions WHERE transaction_id = ?")) {
            statement.setLong(1, id);
            try (var rs = statement.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(101L, rs.getLong("user_id"));
                assertEquals("Steak Dinner", rs.getString("title"));
                assertEquals(0, new BigDecimal("150000.00").compareTo(rs.getBigDecimal("amount")));
                assertEquals(10L, rs.getLong("category_id"));
                assertEquals("MANUAL", rs.getString("source_type"));
                assertNull(rs.getObject("deleted_at"));
            }
        }
    }

    @Test void putRejectsForeignTransactionWithoutModifyingData() throws Exception {
        long id = create(payload("EXPENSE", "Owner 101", "35000.00", null), 101);
        String updatePayload = """
                {"transactionType":"EXPENSE","title":"Hacked","amount":1.00,
                 "transactionDate":"2026-11-21T19:45:00","categoryId":null,"note":"Hacked"}
                """;
        // User 202 attempts to modify user 101's transaction
        assertEquals(404, request("PUT", "/api/transactions/" + id, updatePayload, jwt(202)).statusCode());

        // Verify data was NOT modified in database
        assertEquals("Owner 101", jdbc.queryForObject(
                "SELECT title FROM transactions WHERE transaction_id = ?", String.class, id));
        assertEquals(new BigDecimal("35000.00"), jdbc.queryForObject(
                "SELECT amount FROM transactions WHERE transaction_id = ?", BigDecimal.class, id));
    }

    @Test void putRejectsNonManualTransactions() throws Exception {
        // Insert a non-MANUAL transaction (e.g. RECEIPT_SCAN) directly into DB
        long id;
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement("""
                     INSERT INTO transactions (user_id, category_id, transaction_type, title, amount, transaction_date, note, source_type)
                     VALUES (101, NULL, 'EXPENSE', 'Receipt Item', 80000.00, '2026-11-21 12:00:00', 'OCR', 'RECEIPT_SCAN')
                     """, Statement.RETURN_GENERATED_KEYS)) {
            statement.executeUpdate();
            var keys = statement.getGeneratedKeys();
            assertTrue(keys.next());
            id = keys.getLong(1);
        }
        String updatePayload = """
                {"transactionType":"EXPENSE","title":"Manual overwrite","amount":50000.00,
                 "transactionDate":"2026-11-21T12:00:00","categoryId":null,"note":null}
                """;
        var response = request("PUT", "/api/transactions/" + id, updatePayload, jwt(101));
        assertEquals(400, response.statusCode());

        // Verify row was not modified
        assertEquals("RECEIPT_SCAN", jdbc.queryForObject(
                "SELECT source_type FROM transactions WHERE transaction_id = ?", String.class, id));
        assertEquals("Receipt Item", jdbc.queryForObject(
                "SELECT title FROM transactions WHERE transaction_id = ?", String.class, id));
    }

    @Test void putValidationRejectsInvalidAmountCategoryAndType() throws Exception {
        long id = create(payload("EXPENSE", "Valid Item", "50000.00", null), 101);
        long beforeCount = count();

        // 1. Invalid amounts
        for (String amount : new String[] { "0", "-100", "10000000000000.00", "1.001" }) {
            String badAmount = """
                    {"transactionType":"EXPENSE","title":"Valid Item","amount":%s,
                     "transactionDate":"2026-11-21T12:00:00","categoryId":null,"note":null}
                    """.formatted(amount);
            assertEquals(400, request("PUT", "/api/transactions/" + id, badAmount, jwt(101)).statusCode());
        }

        // 2. Inactive category (13) -> 403
        String inactiveCat = """
                {"transactionType":"EXPENSE","title":"Valid Item","amount":50000.00,
                 "transactionDate":"2026-11-21T12:00:00","categoryId":13,"note":null}
                """;
        assertEquals(403, request("PUT", "/api/transactions/" + id, inactiveCat, jwt(101)).statusCode());

        // 3. Foreign category (12 belongs to 202) -> 404
        String foreignCat = """
                {"transactionType":"EXPENSE","title":"Valid Item","amount":50000.00,
                 "transactionDate":"2026-11-21T12:00:00","categoryId":12,"note":null}
                """;
        assertEquals(404, request("PUT", "/api/transactions/" + id, foreignCat, jwt(101)).statusCode());

        // 4. Category type mismatch (14 is INCOME, transaction is EXPENSE) -> 400
        String mismatchedType = """
                {"transactionType":"EXPENSE","title":"Valid Item","amount":50000.00,
                 "transactionDate":"2026-11-21T12:00:00","categoryId":14,"note":null}
                """;
        assertEquals(400, request("PUT", "/api/transactions/" + id, mismatchedType, jwt(101)).statusCode());

        // Ensure row was unchanged
        assertEquals("Valid Item", jdbc.queryForObject(
                "SELECT title FROM transactions WHERE transaction_id = ?", String.class, id));
        assertEquals(new BigDecimal("50000.00"), jdbc.queryForObject(
                "SELECT amount FROM transactions WHERE transaction_id = ?", BigDecimal.class, id));
        assertEquals(beforeCount, count());
    }

    @Test void deleteSoftDeletesAndExcludesFromGetListAndDetail() throws Exception {
        long idA = create(payload("EXPENSE", "Keep Item", "30000.00", null), 101);
        long idB = create(payload("EXPENSE", "Delete Item", "40000.00", null), 101);

        // Delete idB
        assertEquals(204, request("DELETE", "/api/transactions/" + idB, null, jwt(101)).statusCode());

        // Soft-deleted in DB: deleted_at is set, row still exists in table
        Timestamp deletedAt = jdbc.queryForObject(
                "SELECT deleted_at FROM transactions WHERE transaction_id = ?", Timestamp.class, idB);
        assertNotNull(deletedAt);

        // GET /api/transactions/{idB} returns 404
        assertEquals(404, request("GET", "/api/transactions/" + idB, null, jwt(101)).statusCode());

        // GET /api/transactions does not contain idB, but contains idA
        var listResponse = request("GET", null, jwt(101));
        assertEquals(200, listResponse.statusCode());
        assertTrue(containsId(listResponse.body(), idA));
        assertFalse(containsId(listResponse.body(), idB));

        // Repeating delete on already deleted transaction returns 404
        assertEquals(404, request("DELETE", "/api/transactions/" + idB, null, jwt(101)).statusCode());
    }

    @Test void deleteForeignTransactionReturns404AndHasNoEffect() throws Exception {
        long id = create(payload("EXPENSE", "Owner 101 Item", "25000.00", null), 101);

        // User 202 tries to delete user 101's transaction
        assertEquals(404, request("DELETE", "/api/transactions/" + id, null, jwt(202)).statusCode());

        // Transaction remains active
        assertNull(jdbc.queryForObject(
                "SELECT deleted_at FROM transactions WHERE transaction_id = ?", Timestamp.class, id));
    }

    @Test void updateRollbackOnDatabaseFailure() throws Exception {
        long id = create(payload("EXPENSE", "Original Title", "50000.00", null), 101);
        String updatePayload = """
                {"transactionType":"EXPENSE","title":"Rollback Title","amount":90000.00,
                 "transactionDate":"2026-11-21T18:30:00","categoryId":null,"note":null}
                """;

        clearInvocations(repository);
        doAnswer(invocation -> {
            throw new IllegalStateException("QA injected failure during readback after update");
        }).when(repository).findByIdAndUserId(eq(id), eq(101L));

        try {
            assertEquals(500, request("PUT", "/api/transactions/" + id, updatePayload, jwt(101)).statusCode());
            // Assert transaction was rolled back: title and amount in DB are still the original!
            assertEquals("Original Title", jdbc.queryForObject(
                    "SELECT title FROM transactions WHERE transaction_id = ?", String.class, id));
            assertEquals(new BigDecimal("50000.00"), jdbc.queryForObject(
                    "SELECT amount FROM transactions WHERE transaction_id = ?", BigDecimal.class, id));
        } finally {
            reset(repository);
        }
    }
}
