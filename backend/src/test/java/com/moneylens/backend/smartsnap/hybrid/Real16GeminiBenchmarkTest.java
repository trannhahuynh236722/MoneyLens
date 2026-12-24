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
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * Gate 4: Real Gemini Dual-Model Benchmark on GroceryStore Real16 (NEW01-NEW08 only).
 * - Uses MoneyLens Hybrid Gateway, CloudPrivacySanitizer, ProcessingConsentService, and ProviderBudgetGuard.
 * - Strictly bounded to 8 requests for gemini-3.5-flash-lite and 8 requests for gemini-3.8-flash (16 max total).
 * - Max concurrency = 1, zero automatic retries, never logs base64 or API keys.
 */
@EnabledIfSystemProperty(named = "moneylens.mariadb.qa", matches = "true")
@org.junit.jupiter.api.condition.EnabledIf("benchmarkRequested")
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
@Import(Real16GeminiBenchmarkTest.QaDataSourceConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class Real16GeminiBenchmarkTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    static final Path CREDIT_DDL = Path.of("docs/migrations/smart-snap-credits/smart-snap-credits.up.sql.proposed");
    static final Path TX_LINK_DDL = Path.of("docs/migrations/smart-snap-tx-link/smart-snap-tx-link.up.sql.proposed");
    static final Path HYBRID_UP_DDL = Path.of("docs/migrations/smart-snap-hybrid-ai/smart-snap-hybrid-ai.up.sql.proposed");
    static final Path LOCKED_MANIFEST = Path.of("../docs/evaluation/real-images/grocerystore-real16/ground_truth_locked.json");
    static final Path RAW_OUTPUT_PATH = Path.of("../docs/evaluation/real-images/grocerystore-real16/gemini_38_flash_raw.json");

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

    static boolean benchmarkRequested() {
        return Boolean.getBoolean("moneylens.real16.gemini") || Boolean.getBoolean("moneylens.gate3d.real");
    }

    @Test
    @EnabledIfSystemProperty(named = "moneylens.gate3d.real", matches = "true")
    void executeSeparatelyApprovedGate3dBenchmark() throws Exception {
        if (Boolean.getBoolean("moneylens.real16.gemini") || Boolean.getBoolean("jdk.httpclient.enableAllMethodRetry")
                || !Boolean.getBoolean("jdk.httpclient.disableRetryConnect")) {
            throw new IllegalStateException("Gate 3D must run alone without POST retries");
        }
        var run = new Gate3dBenchmark(objectMapper, Clock.systemUTC());
        var root = Path.of("../docs/evaluation/gate3c-qa-products").toRealPath();
        var approval = requiredPath("moneylens.gate3d.approval");
        var routes = requiredPath("moneylens.gate3d.routing");
        String approvalHash = Gate3dBenchmark.hash(Files.readAllBytes(approval));
        String routesHash = Gate3dBenchmark.hash(Files.readAllBytes(routes));
        var plan = run.loadPlan(root, approval, routes);
        var proof = requiredPath("moneylens.gate3d.verification");
        String apiKey = System.getenv("MONEYLENS_GEMINI_API_KEY");
        assertTrue(apiKey != null && !apiKey.isBlank(), "Use the existing DPAPI-backed key");
        String keyHash = Gate3dBenchmark.hash(apiKey.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var quota = run.verifyProject(proof, plan.projectId(), keyHash, plan.limit());
        Runnable verify = () -> {
            try {
                if (!approvalHash.equals(Gate3dBenchmark.hash(Files.readAllBytes(approval)))
                        || !routesHash.equals(Gate3dBenchmark.hash(Files.readAllBytes(routes)))
                        || !quota.equals(run.verifyProject(proof, plan.projectId(), keyHash, plan.limit()))) {
                    throw new IllegalStateException("Project verification changed during benchmark");
                }
            } catch (java.io.IOException failure) {
                throw new IllegalStateException("Project verification is unavailable", failure);
            }
        };
        String stateRoot = System.getenv("LOCALAPPDATA");
        assertTrue(stateRoot != null && !stateRoot.isBlank(), "Persistent per-user storage is unavailable");
        var state = Path.of(stateRoot).toRealPath().resolve("MoneyLens-SS06-Gate3D");
        var props = new SmartSnapHybridProperties(true, SmartSnapHybridProperties.ProviderMode.GEMINI, false,
                Gate3dBenchmark.MODEL, apiKey, "https://generativelanguage.googleapis.com",
                5000, 15000, 900_000, 1024, 1200,
                Math.min(15, quota.rpm()), Math.min(250_000L, quota.tpm()), quota.remainingRpd(),
                1, Math.min(15, quota.rpm()), 6, 60, false, "", "minimal", "America/Los_Angeles", "2026-12-v1",
                true, true, true, false);
        assertTrue(props.isRealProviderConfigured(), "Flash-Lite provider is not configured");
        jdbc.update("""
                INSERT INTO users (user_id, full_name, email, password_hash, account_status)
                VALUES (301, 'Gate 3D QA', 'gate3d-qa@example.com', 'hash', 'ACTIVE')
                """);
        initializer.initializeForUser(301L);
        var provider = new GeminiDeepAnalysisProvider(props, objectMapper,
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        var budget = new ProviderBudgetGuard(new AdaptiveProviderBudgetStore(jdbc, objectMapper, props),
                props, Clock.systemUTC());
        run.execute(state, plan, verify, provider, recordingProvider -> {
            var gateway = new HybridAnalysisOrchestrator(props, creditService, new ProcessingConsentService(),
                    new CloudPrivacySanitizer(), budget, recordingProvider, new StructuredResponseValidator(objectMapper),
                    objectMapper);
            org.springframework.test.util.ReflectionTestUtils.setField(gateway, "approvedQaCropSha256",
                    String.join(",", plan.crops().stream().map(Gate3dBenchmark.Crop::hash).toList()));
            return (key, request) -> gateway.analyze(301L, List.of(key), request);
        }, 61_000L / Math.min(15, quota.rpm()));
    }

    private static Path requiredPath(String property) {
        String value = System.getProperty(property);
        assertTrue(value != null && !value.isBlank(), "Required Gate 3D evidence is missing");
        return Path.of(value);
    }

    @Test
    @EnabledIfSystemProperty(named = "moneylens.real16.gemini", matches = "true")
    void executeDualModelReal16Benchmark() throws Exception {
        String apiKey = System.getenv("MONEYLENS_GEMINI_API_KEY");
        assertTrue(apiKey != null && !apiKey.isBlank(), "MONEYLENS_GEMINI_API_KEY must be injected via process env");

        JsonNode manifest = objectMapper.readTree(Files.readString(LOCKED_MANIFEST));
        Set<String> approvedHashes = new HashSet<>();
        for (JsonNode h : manifest.path("approvedCloudHashes")) {
            approvedHashes.add(h.asString().toLowerCase());
        }
        assertEquals(8, approvedHashes.size(), "Expected exactly 8 approvedCloudHashes (NEW01-NEW08)");

        List<JsonNode> cloudItems = new ArrayList<>();
        for (JsonNode item : manifest.path("items")) {
            if ("unseen_to_product_memory".equals(item.path("group").asString()) && item.path("allowCloudUpload").asBoolean()) {
                cloudItems.add(item);
            }
        }
        assertEquals(8, cloudItems.size(), "Expected exactly 8 NEW01-NEW08 items");

        jdbc.update("DELETE FROM smart_snap_provider_usage_windows");
        jdbc.update("DELETE FROM smart_snap_provider_dispatches");
        jdbc.update("DELETE FROM smart_snap_processing_consents");
        jdbc.update("DELETE FROM smart_snap_analysis_requests");
        jdbc.update("DELETE FROM users WHERE user_id IN (301, 302)");
        jdbc.update("""
                INSERT INTO users (user_id, full_name, email, password_hash, account_status)
                VALUES (301, 'Real16 Eval Flash-Lite', 'real16lite@example.com', 'hash', 'ACTIVE'),
                       (302, 'Real16 Eval Flash', 'real16flash@example.com', 'hash', 'ACTIVE')
                """);
        initializer.initializeForUser(301L);
        initializer.initializeForUser(302L);

        List<Map<String, Object>> allResults = new ArrayList<>();
        // Note: gemini-3.5-flash-lite already consumed 8/8 authorized requests in the prior run; run ONLY gemini-3.8-flash (0/8 used so far).
        allResults.addAll(runModel("gemini-3.8-flash", "low", 5, 20, 13000L, 302L, apiKey, cloudItems, approvedHashes, 250_000L, false));

        Files.writeString(RAW_OUTPUT_PATH, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(allResults));
        System.out.println("[REAL16_GEMINI] WROTE_RAW_RESULTS=" + RAW_OUTPUT_PATH.toAbsolutePath() + " totalRecords=" + allResults.size());
    }

    private List<Map<String, Object>> runModel(
            String modelName,
            String thinkingLevel,
            int rpmLimit,
            int rpdLimit,
            long sleepMsBetweenCalls,
            long userId,
            String apiKey,
            List<JsonNode> cloudItems,
            Set<String> approvedHashes,
            long tpmLimit,
            boolean independentlyApproved
    ) throws Exception {
        var props = new SmartSnapHybridProperties(
                true, SmartSnapHybridProperties.ProviderMode.GEMINI, false,
                modelName, apiKey, "https://generativelanguage.googleapis.com",
                5000, 15000, 1048576, 1024, 1200,
                rpmLimit, tpmLimit, rpdLimit, 1, 10, 15, 60, false, "",
                thinkingLevel, "America/Los_Angeles", "2026-12-v1",
                true, true, true, false
        );
        assertTrue(props.isRealProviderConfigured(), "Provider must pass all safety gates for " + modelName);

        var store = new AdaptiveProviderBudgetStore(jdbc, objectMapper, props);
        var guard = new ProviderBudgetGuard(store, props, Clock.systemUTC());
        var provider = new GeminiDeepAnalysisProvider(
                props, objectMapper, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        var orchestrator = new HybridAnalysisOrchestrator(
                props, creditService, new ProcessingConsentService(), new CloudPrivacySanitizer(),
                guard, provider, new StructuredResponseValidator(objectMapper), objectMapper);

        if (independentlyApproved) {
            org.springframework.test.util.ReflectionTestUtils.setField(orchestrator, "approvedQaCropSha256",
                    String.join(",", approvedHashes));
        }

        List<Map<String, Object>> results = new ArrayList<>();
        for (int i = 0; i < cloudItems.size(); i++) {
            JsonNode item = cloudItems.get(i);
            String imageId = item.path("imageId").asString();
            Path imgPath = Path.of("..").resolve(item.path("imagePath").asString()).normalize();
            byte[] bytes = Files.readAllBytes(imgPath);
            String sha256 = SmartSnapRequestFingerprint.sha256Hex(bytes);
            assertTrue(approvedHashes.contains(sha256), "Refusing unapproved hash for " + imageId);

            String clientReqId = UUID.randomUUID().toString();
            HybridAnalyzeRequest req = new HybridAnalyzeRequest(
                    SmartSnapAnalysisMode.DEEP_OBJECT,
                    Base64.getEncoder().encodeToString(bytes),
                    null,
                    null,
                    new HybridAnalyzeRequest.CloudConsentAttestation(
                            true, true, true, true, true, false, "2026-12-v1", sha256),
                    clientReqId
            );

            Map<String, Object> record = new LinkedHashMap<>();
            record.put("imageId", imageId);
            record.put("modelId", modelName);
            record.put("clientRequestId", clientReqId);
            record.put("sha256", sha256);

            long t0 = System.nanoTime();
            boolean shouldPace = false;
            try {
                HybridAnalyzeResponse resp = orchestrator.analyze(userId, List.of(UUID.randomUUID().toString()), req);
                shouldPace = true;
                long e2eMs = (System.nanoTime() - t0) / 1_000_000L;
                record.put("requestStatus", resp.requestStatus().name());
                record.put("structuredOutput", resp.structuredOutput());
                record.put("warnings", resp.warnings());
                record.put("endToEndLatencyMs", e2eMs);

                Map<String, Object> dispatch = jdbc.queryForMap(
                        "SELECT dispatch_status, http_status, actual_input_tokens, actual_output_tokens, latency_ms, outcome_code "
                                + "FROM smart_snap_provider_dispatches WHERE request_id = ?",
                        resp.requestId());

                record.put("dispatchStatus", dispatch.get("dispatch_status"));
                record.put("providerHttpStatus", dispatch.get("http_status"));
                record.put("inputTokens", dispatch.get("actual_input_tokens"));
                record.put("outputTokens", dispatch.get("actual_output_tokens"));
                record.put("providerLatencyMs", dispatch.get("latency_ms"));
                record.put("errorCode", dispatch.get("outcome_code"));
            } catch (Exception ex) {
                long e2eMs = (System.nanoTime() - t0) / 1_000_000L;
                record.put("requestStatus", "EXCEPTION");
                record.put("endToEndLatencyMs", e2eMs);
                record.put("errorCode", ex.getClass().getSimpleName());
                record.put("errorMessage", ex.getMessage());
                System.out.println("[REAL16_GEMINI_ERR] model=" + modelName + " imageId=" + imageId + " ex=" + ex.getClass().getSimpleName());
            }
            results.add(record);
            // Persist incrementally after every single request so a post-check failure never loses received evidence
            Files.writeString(RAW_OUTPUT_PATH, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(results));
            System.out.printf("[REAL16_GEMINI] model=%s imageId=%s status=%s http=%s inTok=%s outTok=%s latMs=%s%n",
                    modelName, imageId, record.get("requestStatus"), record.get("providerHttpStatus"),
                    record.get("inputTokens"), record.get("outputTokens"), record.get("providerLatencyMs"));
            if (shouldPace && i + 1 < cloudItems.size()) {
                Thread.sleep(sleepMsBetweenCalls);
            }
        }
        return results;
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
