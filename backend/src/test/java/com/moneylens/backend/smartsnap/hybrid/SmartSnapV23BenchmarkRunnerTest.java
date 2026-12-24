package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.qa.QaMariaDbSupport;
import com.moneylens.backend.smartsnap.credit.SmartSnapAnalysisMode;
import com.moneylens.backend.smartsnap.credit.SmartSnapCreditService;
import com.moneylens.backend.smartsnap.credit.SmartSnapEntitlementInitializer;
import com.moneylens.backend.smartsnap.credit.SmartSnapRequestFingerprint;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeRequest;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeResponse;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in SS-03 V2.3 Dual-Model Benchmark Runner (Pipeline C: gemini-3.5-flash-lite, Pipeline D: gemini-3.8-flash).
 * - Enforces approvedHashes allowlist from docs/evaluation/ss03-v2-3-ground-truth-manifest.json.
 * - Enforces maxConcurrency=1, zero retries, max 8 calls per model (16 total).
 * - Shares a single durable MariaDB ProviderBudgetStore scope across both models.
 */
@EnabledIfSystemProperty(named = "moneylens.mariadb.qa", matches = "true")
@EnabledIfSystemProperty(named = "moneylens.v23.benchmark", matches = "true")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-qa",
        "spring.sql.init.mode=never",
        "moneylens.smartsnap.credits.enabled=true",
        "moneylens.smartsnap.credits.lease-seconds=60",
        "moneylens.smartsnap.credits.gemini-configured=true",
        "moneylens.smartsnap.hybrid.enabled=true",
        "moneylens.smartsnap.hybrid.provider-mode=DISABLED"
})
@Import(SmartSnapV23BenchmarkRunnerTest.QaDataSourceConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SmartSnapV23BenchmarkRunnerTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    static final Path CREDIT_DDL = Path.of("docs/migrations/smart-snap-credits/smart-snap-credits.up.sql.proposed");
    static final Path TX_LINK_DDL = Path.of("docs/migrations/smart-snap-tx-link/smart-snap-tx-link.up.sql.proposed");
    static final Path HYBRID_UP_DDL = Path.of("docs/migrations/smart-snap-hybrid-ai/smart-snap-hybrid-ai.up.sql.proposed");
    static final Path MANIFEST_PATH = Path.of("../docs/evaluation/ss03-v2-3-ground-truth-manifest.json");
    static final int MAX_CALLS_PER_MODEL = 8;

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

    @Autowired JdbcTemplate jdbc;
    @Autowired SmartSnapEntitlementInitializer initializer;
    @Autowired SmartSnapCreditService creditService;
    @Autowired ObjectMapper objectMapper;

    @BeforeAll
    static void initSchema() throws Exception {
        try (Connection conn = QaMariaDbSupport.connect(DATABASE, QA_DATABASE)) {
            new ResourceDatabasePopulator(new ClassPathResource("qa/auth-users-contract.sql")).populate(conn);
            try (var st = conn.createStatement()) {
                st.execute("""
                        CREATE TABLE snaps (
                            snap_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                            user_id BIGINT NOT NULL,
                            image_url VARCHAR(1000) NULL,
                            scan_type ENUM('PRODUCT','RECEIPT','BASKET','BARCODE') NOT NULL,
                            status ENUM('PENDING','PROCESSING','NEED_CONFIRMATION','CONFIRMED','FAILED','DELETED') NOT NULL DEFAULT 'PENDING',
                            confirmed_at DATETIME NULL,
                            CONSTRAINT fk_snaps_user FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE ON UPDATE RESTRICT
                        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                        """);
                st.execute("""
                        CREATE TABLE transactions (
                            transaction_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                            user_id BIGINT NOT NULL,
                            UNIQUE KEY uq_transactions_user_tx (user_id, transaction_id),
                            CONSTRAINT fk_transactions_user FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE
                        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                        """);
            }
            executeUncommentedSql(conn, TX_LINK_DDL);
            executeUncommentedSql(conn, CREDIT_DDL);
            executeUncommentedSql(conn, HYBRID_UP_DDL);
        }
    }

    @Test
    void runApprovedRealImageBenchmarkOrReportPending() throws Exception {
        assertTrue(Files.exists(MANIFEST_PATH), "Ground truth manifest missing: " + MANIFEST_PATH);
        JsonNode manifest = objectMapper.readTree(Files.readString(MANIFEST_PATH));

        Set<String> approvedHashes = new HashSet<>();
        for (JsonNode h : manifest.path("approvedHashes")) {
            approvedHashes.add(h.asString().toLowerCase());
        }
        JsonNode items = manifest.path("items");
        if (!items.isArray() || items.isEmpty()) {
            System.out.println("[V23_BENCHMARK] PENDING_REAL_IMAGES: 0 approved real product images in manifest; 0/16 Gemini calls used.");
            return;
        }

        String apiKey = System.getenv("MONEYLENS_GEMINI_API_KEY");
        assertTrue(apiKey != null && !apiKey.isBlank(), "MONEYLENS_GEMINI_API_KEY must be set in process env");

        jdbc.update("DELETE FROM users WHERE user_id IN (201, 202)");
        jdbc.update("""
                INSERT INTO users (user_id, full_name, email, password_hash, account_status)
                VALUES (201, 'V23 Eval Flash-Lite', 'v23lite@example.com', 'hash', 'ACTIVE'),
                       (202, 'V23 Eval Flash', 'v23flash@example.com', 'hash', 'ACTIVE')
                """);
        initializer.initializeForUser(201L);
        initializer.initializeForUser(202L);

        runModelPass("gemini-3.5-flash-lite", "minimal", 201L, apiKey, items, approvedHashes);
        runModelPass("gemini-3.8-flash", "low", 202L, apiKey, items, approvedHashes);
    }

    private void runModelPass(
            String modelName,
            String thinkingLevel,
            long userId,
            String apiKey,
            JsonNode items,
            Set<String> approvedHashes
    ) throws Exception {
        int rpm = "gemini-3.8-flash".equals(modelName) ? 5 : 15;
        int rpd = "gemini-3.8-flash".equals(modelName) ? 20 : 500;
        var props = new SmartSnapHybridProperties(
                true, SmartSnapHybridProperties.ProviderMode.GEMINI, false,
                modelName, apiKey, "https://generativelanguage.googleapis.com",
                5000, 15000, 1048576, 1024, 1200,
                rpm, 200_000L, rpd, 1, 8, 15, 60, false, "",
                thinkingLevel, "America/Los_Angeles", "2026-12-v1",
                true, true, true, false
        );
        var store = new AdaptiveProviderBudgetStore(jdbc, objectMapper, props);
        var guard = new ProviderBudgetGuard(store, props, Clock.systemUTC());
        var provider = new GeminiDeepAnalysisProvider(
                props, objectMapper, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        var orchestrator = new HybridAnalysisOrchestrator(
                props, creditService, new ProcessingConsentService(), new CloudPrivacySanitizer(),
                guard, provider, new StructuredResponseValidator(objectMapper), objectMapper);

        int count = 0;
        for (JsonNode item : items) {
            if (count >= MAX_CALLS_PER_MODEL) {
                break;
            }
            Path imgPath = Path.of("..").resolve(item.path("imagePath").asString()).normalize();
            byte[] bytes = Files.readAllBytes(imgPath);
            String sha256 = SmartSnapRequestFingerprint.sha256Hex(bytes);
            assertTrue(approvedHashes.contains(sha256), "Unapproved image hash refused: " + sha256);

            HybridAnalyzeRequest req = new HybridAnalyzeRequest(
                    SmartSnapAnalysisMode.DEEP_OBJECT,
                    Base64.getEncoder().encodeToString(bytes),
                    null,
                    null,
                    new HybridAnalyzeRequest.CloudConsentAttestation(
                            true, true, true, true, true, false, "2026-12-v1", sha256),
                    UUID.randomUUID().toString()
            );
            HybridAnalyzeResponse resp = orchestrator.analyze(userId, List.of(UUID.randomUUID().toString()), req);
            count++;
            System.out.printf("[V23_BENCHMARK] model=%s imageId=%s status=%s product=%s%n",
                    modelName, item.path("imageId").asString(), resp.requestStatus(),
                    resp.structuredOutput() != null ? resp.structuredOutput().productName() : "null");
        }
    }

    private static void executeUncommentedSql(Connection conn, Path path) throws Exception {
        String content = Files.readString(path);
        int start = content.indexOf("/*");
        int end = content.lastIndexOf("*/");
        assertTrue(start >= 0 && end > start);
        String ddl = content.substring(start + 2, end).trim();
        for (String stmt : ddl.split(";")) {
            String trimmed = stmt.trim();
            if (!trimmed.isEmpty()) {
                try (var st = conn.createStatement()) {
                    st.execute(trimmed);
                }
            }
        }
    }
}
