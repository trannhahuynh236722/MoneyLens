package com.moneylens.backend.category;

import com.moneylens.backend.qa.QaMariaDbSupport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
 * Isolated MariaDB 10.4.32 HTTP + InnoDB QA integration suite for Financial Categories API.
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
@Import(CategoryMariaDbIntegrationTest.QaDataSourceConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CategoryMariaDbIntegrationTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");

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
    @MockitoSpyBean private CategoryRepository repository;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @BeforeAll
    static void initialize(@Autowired DataSource source, @Autowired CategoryService service) throws Exception {
        try (var connection = source.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertNotEquals("moneylens_db", connection.getCatalog());
        }
        assertTrue(AopUtils.isAopProxy(service), "Transactional advice must be active on CategoryService");
        new ResourceDatabasePopulator(new ClassPathResource("qa/mariadb-schema.sql")).execute(source);
    }

    @BeforeEach
    void resetQaFixture() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertEquals(QA_DATABASE, connection.getCatalog());
            assertTrue(DATABASE.isRunning());
        }
        jdbc.update("DELETE FROM transactions");
        jdbc.update("DELETE FROM categories");
        jdbc.update("""
                INSERT INTO categories(category_id,user_id,name,type,icon_key,color_hex,is_default,is_active) VALUES
                 (10,NULL,'QA shared expense','EXPENSE','food','#FFE9CF',0,1),
                 (11,101,'QA own expense','EXPENSE','food','#E3F1FF',0,1),
                 (12,202,'QA other expense','EXPENSE','car','#FBE2EC',0,1),
                 (13,101,'QA inactive expense','EXPENSE','other',NULL,0,0),
                 (14,101,'QA own income','INCOME','wallet','#E3F3ED',0,1),
                 (15,NULL,'QA inactive system','EXPENSE',NULL,NULL,0,0)
                """);
    }

    @AfterAll
    static void closeHttpClient() {
        HTTP.close();
    }

    private String jwt(long userId) {
        Instant now = Instant.now();
        return encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder()
                        .issuer("moneylens-qa")
                        .subject(Long.toString(userId))
                        .issuedAt(now)
                        .expiresAt(now.plusSeconds(600))
                        .build()
        )).getTokenValue();
    }

    private HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json");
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

    private JsonNode findById(JsonNode array, long id) {
        for (JsonNode node : array) {
            if (node.get("categoryId").asLong() == id) {
                return node;
            }
        }
        return null;
    }

    @Test
    void jwtRequiredAndInvalidTokensRejected() throws Exception {
        assertEquals(401, send("GET", "/api/v1/finance/categories", null, null).statusCode());
        assertEquals(401, send("POST", "/api/v1/finance/categories",
                "{\"type\":\"EXPENSE\",\"name\":\"Test\"}", "invalid-token").statusCode());
        assertEquals(401, send("PUT", "/api/v1/finance/categories/11",
                "{\"type\":\"EXPENSE\",\"name\":\"Test\"}", null).statusCode());
        assertEquals(401, send("PATCH", "/api/v1/finance/categories/11/archive",
                "{\"archived\":true}", "invalid-token").statusCode());
    }

    @Test
    void getVisibilitySeparatesSystemOwnedActiveAndArchivedAndIsolatesUsers() throws Exception {
        var res = send("GET", "/api/v1/finance/categories", null, jwt(101));
        assertEquals(200, res.statusCode());
        JsonNode list = json.readTree(res.body());

        // Permitted active system category visible
        JsonNode sys10 = findById(list, 10L);
        assertNotNull(sys10);
        assertTrue(sys10.get("systemCategory").asBoolean());
        assertEquals("SYSTEM", sys10.get("ownership").asText());

        // Own active & archived categories visible
        JsonNode own11 = findById(list, 11L);
        assertNotNull(own11);
        assertFalse(own11.get("systemCategory").asBoolean());
        assertTrue(own11.get("active").asBoolean());
        assertFalse(own11.get("archived").asBoolean());

        JsonNode archived13 = findById(list, 13L);
        assertNotNull(archived13);
        assertFalse(archived13.get("active").asBoolean());
        assertTrue(archived13.get("archived").asBoolean());

        JsonNode income14 = findById(list, 14L);
        assertNotNull(income14);
        assertEquals("INCOME", income14.get("type").asText());

        // User B private category (12) and inactive system category (15) MUST NOT be visible
        assertNull(findById(list, 12L));
        assertNull(findById(list, 15L));

        // includeArchived=false hides 13
        var activeOnly = send("GET", "/api/v1/finance/categories?includeArchived=false", null, jwt(101));
        assertEquals(200, activeOnly.statusCode());
        JsonNode activeList = json.readTree(activeOnly.body());
        assertNull(findById(activeList, 13L));
        assertNotNull(findById(activeList, 11L));
    }

    @Test
    void createIncomeAndExpenseCategoriesAndRejectDuplicatesAndInvalidPayloads() throws Exception {
        long beforeCount = jdbc.queryForObject("SELECT COUNT(*) FROM categories", Long.class);

        var incomeRes = send("POST", "/api/v1/finance/categories",
                "{\"type\":\"INCOME\",\"name\":\"  Freelance  \",\"iconKey\":\"wallet\",\"colorHex\":\"#e3f3ed\"}",
                jwt(101));
        assertEquals(201, incomeRes.statusCode());
        JsonNode income = json.readTree(incomeRes.body());
        assertEquals("Freelance", income.get("name").asText());
        assertEquals("INCOME", income.get("type").asText());
        assertEquals("#E3F3ED", income.get("colorHex").asText());
        assertFalse(income.get("defaultCategory").asBoolean());

        var expenseRes = send("POST", "/api/v1/finance/categories",
                "{\"type\":\"EXPENSE\",\"name\":\"Snacks\",\"iconKey\":\"food\",\"colorHex\":\"#ffe9cf\",\"defaultCategory\":true}",
                jwt(101));
        assertEquals(201, expenseRes.statusCode());
        JsonNode expense = json.readTree(expenseRes.body());
        assertTrue(expense.get("defaultCategory").asBoolean());

        // Same name under different type OR different user is allowed
        assertEquals(201, send("POST", "/api/v1/finance/categories",
                "{\"type\":\"EXPENSE\",\"name\":\"Freelance\"}", jwt(101)).statusCode());
        assertEquals(201, send("POST", "/api/v1/finance/categories",
                "{\"type\":\"EXPENSE\",\"name\":\"Snacks\"}", jwt(202)).statusCode());

        // Duplicate name within same user + type (case-insensitive) -> 409
        assertEquals(409, send("POST", "/api/v1/finance/categories",
                "{\"type\":\"EXPENSE\",\"name\":\"snacks\"}", jwt(101)).statusCode());

        // Invalid payloads -> 400
        long countBeforeBad = jdbc.queryForObject("SELECT COUNT(*) FROM categories", Long.class);
        for (String badBody : List.of(
                "{\"type\":\"EXPENSE\",\"name\":\"   \"}",
                "{\"type\":\"EXPENSE\",\"name\":\"" + "a".repeat(81) + "\"}",
                "{\"type\":\"TRANSFER\",\"name\":\"BadType\"}",
                "{\"type\":\"INCOME\",\"name\":\"BadDefault\",\"defaultCategory\":true}",
                "{\"type\":\"EXPENSE\",\"name\":\"BadColor\",\"colorHex\":\"#12345\"}",
                "{\"type\":\"EXPENSE\",\"name\":\"Extra\",\"userId\":202}"
        )) {
            assertEquals(400, send("POST", "/api/v1/finance/categories", badBody, jwt(101)).statusCode());
        }
        assertEquals(beforeCount + 4, countBeforeBad);
        assertEquals(countBeforeBad, jdbc.queryForObject("SELECT COUNT(*) FROM categories", Long.class));
    }

    @Test
    void ownershipAndSystemCategoryProtectionEnforcedAgainstRealRows() throws Exception {
        // User 101 cannot update or archive User 202 category (12) -> 404
        assertEquals(404, send("PUT", "/api/v1/finance/categories/12",
                "{\"type\":\"EXPENSE\",\"name\":\"Hijacked\"}", jwt(101)).statusCode());
        assertEquals(404, send("PATCH", "/api/v1/finance/categories/12/archive",
                "{\"archived\":true}", jwt(101)).statusCode());
        assertEquals("QA other expense", jdbc.queryForObject(
                "SELECT name FROM categories WHERE category_id = 12", String.class));
        assertTrue(jdbc.queryForObject("SELECT is_active FROM categories WHERE category_id = 12", Boolean.class));

        // User 101 cannot update or archive System category (10) -> 403
        assertEquals(403, send("PUT", "/api/v1/finance/categories/10",
                "{\"type\":\"EXPENSE\",\"name\":\"Mutated System\"}", jwt(101)).statusCode());
        assertEquals(403, send("PATCH", "/api/v1/finance/categories/10/archive",
                "{\"archived\":true}", jwt(101)).statusCode());
        assertEquals("QA shared expense", jdbc.queryForObject(
                "SELECT name FROM categories WHERE category_id = 10", String.class));
        assertTrue(jdbc.queryForObject("SELECT is_active FROM categories WHERE category_id = 10", Boolean.class));
    }

    @Test
    void referencedCategoryRestrictsNameAndTypeChangesButAllowsMetadataAndArchivingWithoutDeletingTransactions() throws Exception {
        // Create transaction referencing category 11
        var txRes = send("POST", "/api/transactions",
                "{\"transactionType\":\"EXPENSE\",\"title\":\"Coffee\",\"amount\":35000.00,\"transactionDate\":\"2026-11-28T09:00:00\",\"categoryId\":11}",
                jwt(101));
        assertEquals(201, txRes.statusCode());
        long txId = json.readTree(txRes.body()).get("transactionId").asLong();

        // Changing name or type -> 409 Conflict
        assertEquals(409, send("PUT", "/api/v1/finance/categories/11",
                "{\"type\":\"EXPENSE\",\"name\":\"Tea\",\"iconKey\":\"food\"}", jwt(101)).statusCode());
        assertEquals(409, send("PUT", "/api/v1/finance/categories/11",
                "{\"type\":\"INCOME\",\"name\":\"QA own expense\",\"iconKey\":\"food\"}", jwt(101)).statusCode());
        assertEquals("QA own expense", jdbc.queryForObject(
                "SELECT name FROM categories WHERE category_id = 11", String.class));

        // Keeping name & type allows updating icon, color, defaultCategory
        var metaRes = send("PUT", "/api/v1/finance/categories/11",
                "{\"type\":\"EXPENSE\",\"name\":\"QA own expense\",\"iconKey\":\"bag\",\"colorHex\":\"#fbe2ec\",\"defaultCategory\":true}",
                jwt(101));
        assertEquals(200, metaRes.statusCode());
        assertEquals("bag", json.readTree(metaRes.body()).get("iconKey").asText());
        assertTrue(json.readTree(metaRes.body()).get("defaultCategory").asBoolean());

        // Archiving category 11 preserves transaction row
        var archRes = send("PATCH", "/api/v1/finance/categories/11/archive", "{\"archived\":true}", jwt(101));
        assertEquals(200, archRes.statusCode());
        assertTrue(json.readTree(archRes.body()).get("archived").asBoolean());
        assertFalse(json.readTree(archRes.body()).get("defaultCategory").asBoolean());

        assertEquals(11L, jdbc.queryForObject(
                "SELECT category_id FROM transactions WHERE transaction_id = ? AND deleted_at IS NULL",
                Long.class, txId));

        // Archived category rejected on new transaction creation (existing TransactionService contract)
        assertEquals(403, send("POST", "/api/transactions",
                "{\"transactionType\":\"EXPENSE\",\"title\":\"Blocked\",\"amount\":10000.00,\"transactionDate\":\"2026-11-28T09:05:00\",\"categoryId\":11}",
                jwt(101)).statusCode());

        // Restoring archived category 11 allows new transaction again
        var restoreRes = send("PATCH", "/api/v1/finance/categories/11/archive", "{\"archived\":false}", jwt(101));
        assertEquals(200, restoreRes.statusCode());
        assertTrue(json.readTree(restoreRes.body()).get("active").asBoolean());
        assertEquals(201, send("POST", "/api/transactions",
                "{\"transactionType\":\"EXPENSE\",\"title\":\"Allowed again\",\"amount\":10000.00,\"transactionDate\":\"2026-11-28T09:10:00\",\"categoryId\":11}",
                jwt(101)).statusCode());
    }

    @Test
    void defaultSwitchingAndLastActiveCategoryProtectionWorkAcrossRealTransactions() throws Exception {
        // Set 11 as default
        assertEquals(200, send("PUT", "/api/v1/finance/categories/11",
                "{\"type\":\"EXPENSE\",\"name\":\"QA own expense\",\"defaultCategory\":true}", jwt(101)).statusCode());

        // Create second default expense category 20 -> 11 automatically cleared
        var create20 = send("POST", "/api/v1/finance/categories",
                "{\"type\":\"EXPENSE\",\"name\":\"Groceries\",\"defaultCategory\":true}", jwt(101));
        assertEquals(201, create20.statusCode());
        long id20 = json.readTree(create20.body()).get("categoryId").asLong();

        assertFalse(jdbc.queryForObject("SELECT is_default FROM categories WHERE category_id = 11", Boolean.class));
        assertTrue(jdbc.queryForObject("SELECT is_default FROM categories WHERE category_id = ?", Boolean.class, id20));

        // Archiving default id20 promotes remaining active user EXPENSE category (11)
        var archive20 = send("PATCH", "/api/v1/finance/categories/" + id20 + "/archive",
                "{\"archived\":true}", jwt(101));
        assertEquals(200, archive20.statusCode());
        assertFalse(jdbc.queryForObject("SELECT is_default FROM categories WHERE category_id = ?", Boolean.class, id20));
        assertTrue(jdbc.queryForObject("SELECT is_default FROM categories WHERE category_id = 11", Boolean.class));

        // Cannot archive the only active INCOME category (14)
        assertEquals(409, send("PATCH", "/api/v1/finance/categories/14/archive",
                "{\"archived\":true}", jwt(101)).statusCode());
        assertTrue(jdbc.queryForObject("SELECT is_active FROM categories WHERE category_id = 14", Boolean.class));
    }

    @Test
    void concurrentDuplicateCategoryCreationAllowsExactlyOneWinner() throws Exception {
        String payload = "{\"type\":\"EXPENSE\",\"name\":\"Concurrent Cat\",\"defaultCategory\":true}";
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            List<Callable<Integer>> tasks = List.of(
                    () -> {
                        ready.countDown();
                        assertTrue(start.await(5, TimeUnit.SECONDS));
                        return send("POST", "/api/v1/finance/categories", payload, jwt(101)).statusCode();
                    },
                    () -> {
                        ready.countDown();
                        assertTrue(start.await(5, TimeUnit.SECONDS));
                        return send("POST", "/api/v1/finance/categories", payload, jwt(101)).statusCode();
                    }
            );
            var futures = new ArrayList<>(tasks.stream().map(executor::submit).toList());
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            List<Integer> statuses = new ArrayList<>();
            for (var f : futures) {
                statuses.add(f.get(15, TimeUnit.SECONDS));
            }
            assertEquals(1, statuses.stream().filter(s -> s == 201).count());
            assertEquals(1, statuses.stream().filter(s -> s == 409).count());
            assertEquals(1L, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM categories WHERE user_id = 101 AND name = 'Concurrent Cat'", Long.class));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void failureAfterDefaultClearRollsBackEntireInnoDbMutation() throws Exception {
        // Set 11 as current default
        assertEquals(200, send("PUT", "/api/v1/finance/categories/11",
                "{\"type\":\"EXPENSE\",\"name\":\"QA own expense\",\"defaultCategory\":true}", jwt(101)).statusCode());

        long beforeCount = jdbc.queryForObject("SELECT COUNT(*) FROM categories", Long.class);
        AtomicBoolean sawUncommittedInsert = new AtomicBoolean();
        clearInvocations(repository);

        doAnswer(invocation -> {
            sawUncommittedInsert.set(true);
            throw new IllegalStateException("QA injected failure after INSERT");
        }).when(repository).findByIdAndUserId(anyLong(), eq(101L));

        try {
            var res = send("POST", "/api/v1/finance/categories",
                    "{\"type\":\"EXPENSE\",\"name\":\"Should Rollback\",\"defaultCategory\":true}",
                    jwt(101));
            assertEquals(500, res.statusCode());
            assertTrue(sawUncommittedInsert.get());
            assertEquals(beforeCount, jdbc.queryForObject("SELECT COUNT(*) FROM categories", Long.class));
            // Both the INSERT and clearDefaultExpenseCategory(101) were rolled back!
            assertTrue(jdbc.queryForObject("SELECT is_default FROM categories WHERE category_id = 11", Boolean.class));
        } finally {
            reset(repository);
        }
    }
}
