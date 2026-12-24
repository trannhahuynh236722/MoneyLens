package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.qa.QaMariaDbSupport;
import com.moneylens.backend.smartsnap.credit.SmartSnapAnalysisMode;
import com.moneylens.backend.smartsnap.credit.SmartSnapCreditProperties;
import com.moneylens.backend.smartsnap.credit.SmartSnapCreditRepository;
import com.moneylens.backend.smartsnap.credit.SmartSnapCreditService;
import com.moneylens.backend.smartsnap.credit.SmartSnapEntitlementInitializer;
import com.moneylens.backend.smartsnap.credit.SmartSnapExpiredReservationRecovery;
import com.moneylens.backend.smartsnap.credit.SmartSnapRequestFingerprint;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeRequest;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in isolated MariaDB 10.4.32 QA integration test for SS-03 V2.1 Hybrid AI + Budget Guard DDL.
 * Covers UP/DOWN/UP DDL compatibility with approved Smart Snap schemas + all 8 durability/concurrency/recovery/isolation scenarios.
 * Never touches port 3306 or live moneylens_db.
 */
@EnabledIfSystemProperty(named = "moneylens.mariadb.qa", matches = "true")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-qa",
        "spring.sql.init.mode=never",
        "moneylens.smartsnap.credits.enabled=true",
        "moneylens.smartsnap.credits.lease-seconds=60",
        "moneylens.smartsnap.credits.gemini-configured=true",
        "moneylens.smartsnap.hybrid.enabled=true",
        "moneylens.smartsnap.hybrid.provider-mode=FAKE_QA",
        "moneylens.smartsnap.hybrid.project-rpm-limit=10",
        "moneylens.smartsnap.hybrid.project-rpd-limit=40",
        "moneylens.smartsnap.hybrid.max-concurrent-calls=2",
        "moneylens.smartsnap.hybrid.per-account-minute-limit=10",
        "moneylens.smartsnap.hybrid.per-account-daily-limit=20"
})
@Import(SmartSnapHybridMariaDbIntegrationTest.QaDataSourceConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SmartSnapHybridMariaDbIntegrationTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    static final Path CREDIT_DDL = Path.of("docs/migrations/smart-snap-credits/smart-snap-credits.up.sql.proposed");
    static final Path TX_LINK_DDL = Path.of("docs/migrations/smart-snap-tx-link/smart-snap-tx-link.up.sql.proposed");
    static final Path HYBRID_UP_DDL = Path.of("docs/migrations/smart-snap-hybrid-ai/smart-snap-hybrid-ai.up.sql.proposed");
    static final Path HYBRID_DOWN_DDL = Path.of("docs/migrations/smart-snap-hybrid-ai/smart-snap-hybrid-ai.down.sql.proposed");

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
    @Autowired SmartSnapCreditRepository creditRepository;
    @Autowired SmartSnapCreditService creditService;
    @Autowired SmartSnapExpiredReservationRecovery expiredReservationRecovery;
    @Autowired HybridAnalysisOrchestrator orchestrator;
    @Autowired SmartSnapHybridProperties hybridProperties;
    @Autowired ObjectMapper objectMapper;
    @Autowired PlatformTransactionManager transactionManager;

    private static String VALID_JPEG_B64;
    private static String VALID_JPEG_SHA;

    @BeforeAll
    static void applyAllApprovedSmartSnapSchemasAndVerifyUpDownUp() throws Exception {
        VALID_JPEG_B64 = CloudPrivacySanitizerTest.createValidJpegBase64(24, 24);
        VALID_JPEG_SHA = SmartSnapRequestFingerprint.sha256Hex(Base64.getDecoder().decode(VALID_JPEG_B64));

        try (Connection conn = QaMariaDbSupport.connect(DATABASE, QA_DATABASE)) {
            new ResourceDatabasePopulator(new ClassPathResource("qa/auth-users-contract.sql")).populate(conn);
            // Minimal baseline snaps & transactions matching live moneylens_db contract for SS-02P FK compatibility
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
            executeUncommentedSql(conn, Path.of("docs/migrations/wallets/wallets.up.sql.proposed"));
            executeUncommentedSql(conn, TX_LINK_DDL);
            executeUncommentedSql(conn, CREDIT_DDL);
            // Verify clean UP -> DOWN -> UP DDL cycle
            executeUncommentedSql(conn, HYBRID_UP_DDL);
            executeUncommentedSql(conn, HYBRID_DOWN_DDL);
            executeUncommentedSql(conn, HYBRID_UP_DDL);
        }
    }

    @BeforeEach
    void resetUsers() {
        jdbc.update("DELETE FROM smart_snap_provider_usage_windows");
        jdbc.update("DELETE FROM smart_snap_provider_dispatches");
        jdbc.update("DELETE FROM smart_snap_processing_consents");
        jdbc.update("DELETE FROM smart_snap_analysis_requests");
        jdbc.update("DELETE FROM snaps");
        jdbc.update("DELETE FROM users");
        jdbc.update("""
                INSERT INTO users (user_id, full_name, email, password_hash, account_status)
                VALUES (101, 'Hybrid QA User 1', 'hybridqa1@example.com', 'hash', 'ACTIVE'),
                       (102, 'Hybrid QA User 2', 'hybridqa2@example.com', 'hash', 'ACTIVE')
                """);
        initializer.initializeForUser(101L);
        initializer.initializeForUser(102L);
    }

    private static HybridAnalyzeRequest buildValidRequest(String ocrHint, String barcodeHint, String clientReqId) {
        return new HybridAnalyzeRequest(
                SmartSnapAnalysisMode.DEEP_OBJECT,
                VALID_JPEG_B64,
                ocrHint,
                barcodeHint,
                new HybridAnalyzeRequest.CloudConsentAttestation(
                        true, true, true, true, true, false,
                        "2026-12-v1",
                        VALID_JPEG_SHA
                ),
                clientReqId
        );
    }

    @Test
    void scenario1to4_persistsCreditCommitStructuredResultIdempotentReplayAndQuotaAcrossRestart() {
        String idemKey = UUID.randomUUID().toString();
        String clientReqId = UUID.randomUUID().toString();
        var req = buildValidRequest("Vinamilk 180ml it duong", "8934673100123", clientReqId);

        // Scenario 1 & 2: Credit reserve & commit + durable structured result + dispatch & consent audit
        var resp = orchestrator.analyze(101L, List.of(idemKey), req);
        assertFalse(resp.replayed());
        assertEquals(9, resp.creditsRemaining());
        assertEquals("Vinamilk", resp.structuredOutput().brand());

        String reqStatus = jdbc.queryForObject(
                "SELECT status FROM smart_snap_analysis_requests WHERE user_id = 101 AND request_id = ?",
                String.class, resp.requestId());
        assertEquals("SUCCEEDED", reqStatus);

        Integer commitCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM smart_snap_credit_ledger WHERE user_id = 101 AND request_id = ? AND entry_type = 'COMMIT'",
                Integer.class, resp.requestId());
        assertEquals(1, commitCount);

        String dispatchStatus = jdbc.queryForObject(
                "SELECT dispatch_status FROM smart_snap_provider_dispatches WHERE user_id = 101 AND request_id = ?",
                String.class, resp.requestId());
        assertEquals("SUCCEEDED", dispatchStatus);

        String savedCropSha = jdbc.queryForObject(
                "SELECT crop_sha256 FROM smart_snap_processing_consents WHERE user_id = 101 AND request_id = ?",
                String.class, resp.requestId());
        assertEquals(VALID_JPEG_SHA, savedCropSha);

        // Scenario 3: Same-key replay returns persisted result without consuming extra credit or provider quota
        var replay = orchestrator.analyze(101L, List.of(idemKey), req);
        assertTrue(replay.replayed());
        assertEquals(resp.requestId(), replay.requestId());
        assertEquals(9, replay.creditsRemaining());

        // Same key with different payload -> 409 IDEMPOTENCY_PAYLOAD_MISMATCH
        var mismatchReq = buildValidRequest("Omachi 80g", null, clientReqId);
        var mismatchEx = assertThrows(SmartSnapHybridException.class, () ->
                orchestrator.analyze(101L, List.of(idemKey), mismatchReq));
        assertEquals("IDEMPOTENCY_PAYLOAD_MISMATCH", mismatchEx.errorCode());

        // Scenario 4: Fresh store/guard instance reads persisted MariaDB quota windows (survives restart)
        var freshStore = new AdaptiveProviderBudgetStore(jdbc, objectMapper, hybridProperties);
        var freshGuard = new ProviderBudgetGuard(freshStore, hybridProperties, Clock.systemUTC());
        var snapAfterRestart = freshGuard.currentSnapshot(101L);
        assertEquals(1, snapAfterRestart.projectDayCount());
        assertEquals(1, snapAfterRestart.accountDayCount());
        assertEquals(0, snapAfterRestart.activeConcurrency());
    }

    @Test
    void scenario5_concurrentRequestsRespectAtomicQuotaAndConcurrencyLimits() throws Exception {
        var tightProps = new SmartSnapHybridProperties(
                true, SmartSnapHybridProperties.ProviderMode.FAKE_QA, false,
                "gemini-3.5-flash-lite", "", "https://generativelanguage.googleapis.com",
                5000, 15000, 1048576, 1024, 1200,
                3, 200_000L, 40, 2, 10, 20, 60, false, ""
        );
        var store = new AdaptiveProviderBudgetStore(jdbc, objectMapper, tightProps, transactionManager);
        var guard = new ProviderBudgetGuard(store, tightProps, Clock.systemUTC());
        var activeInFlight = new AtomicInteger(0);
        var maxObservedInFlight = new AtomicInteger(0);
        var slowProvider = new FakeGeminiProvider("gemini-3.5-flash-lite") {
            @Override
            public ProviderResult analyze(ProviderRequest request) {
                int nowActive = activeInFlight.incrementAndGet();
                maxObservedInFlight.accumulateAndGet(nowActive, Math::max);
                try {
                    Thread.sleep(250L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    activeInFlight.decrementAndGet();
                }
                return super.analyze(request);
            }
        };
        var concurrentOrch = new HybridAnalysisOrchestrator(
                tightProps, creditService, new ProcessingConsentService(), new CloudPrivacySanitizer(),
                guard, slowProvider, new StructuredResponseValidator(objectMapper), objectMapper
        );

        int threads = 6;
        var pool = Executors.newFixedThreadPool(threads);
        var ready = new CountDownLatch(threads);
        var start = new CountDownLatch(1);
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            tasks.add(() -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS));
                try {
                    long uid = (idx % 2 == 0) ? 101L : 102L;
                    concurrentOrch.analyze(uid, List.of(UUID.randomUUID().toString()),
                            buildValidRequest("Vinamilk 180ml", null, UUID.randomUUID().toString()));
                    return true;
                } catch (SmartSnapHybridException ex) {
                    assertTrue(
                            "PROVIDER_CONCURRENCY_LIMIT".equals(ex.errorCode()) || "PROJECT_RPM_LIMIT".equals(ex.errorCode()),
                            "Unexpected concurrent error code: " + ex.errorCode()
                    );
                    return false;
                }
            });
        }
        var futures = new ArrayList<java.util.concurrent.Future<Boolean>>();
        for (var t : tasks) futures.add(pool.submit(t));
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        int successes = 0;
        for (var f : futures) {
            if (f.get(15, TimeUnit.SECONDS)) successes++;
        }
        pool.shutdownNow();

        assertTrue(maxObservedInFlight.get() <= 2, "Observed concurrent provider calls exceeded maxConcurrentCalls(2): " + maxObservedInFlight.get());
        assertTrue(successes >= 1 && successes <= 3, "Expected <= projectRpmLimit(3), got " + successes);
        var postSnap = guard.currentSnapshot(101L);
        assertEquals(0, postSnap.activeConcurrency());
        assertEquals(successes, postSnap.projectDayCount());
        int totalUsed = (10 - creditService.getCreditSummary(101L).remainingCredits())
                + (10 - creditService.getCreditSummary(102L).remainingCredits());
        assertEquals(successes, totalUsed);
    }

    @Test
    void scenario6_backendRestartRecoveryReclaimsStuckConcurrencySlotsAndExpiredCredits() {
        // Simulate a crashed process that left an expired RESERVED request AND an expired DISPATCHING row holding concurrency=2
        String expiredIdemKey = UUID.randomUUID().toString();
        var reservation = creditService.reserveCreditWithLease(
                101L, expiredIdemKey, "c".repeat(64), SmartSnapAnalysisMode.DEEP_OBJECT, 1
        );
        jdbc.update("""
                INSERT INTO smart_snap_provider_usage_windows
                    (scope_type, scope_key, request_count, token_count, active_concurrency)
                VALUES ('CONCURRENCY_GUARD', 'GLOBAL', 0, 0, 2)
                ON DUPLICATE KEY UPDATE active_concurrency = 2
                """);
        jdbc.update("""
                INSERT INTO smart_snap_provider_dispatches
                    (user_id, request_id, client_request_id, provider_type, model_name, analysis_mode,
                     sanitized_image_sha256, sanitized_image_bytes, estimated_input_tokens,
                     dispatch_status, lease_expires_at, outcome_code, latency_ms)
                VALUES (101, ?, ?, 'GEMINI', 'gemini-3.5-flash-lite', 'DEEP_OBJECT',
                        ?, 512, 2224, 'DISPATCHING', DATE_SUB(UTC_TIMESTAMP(), INTERVAL 10 SECOND), 'DISPATCHING', 0)
                """, reservation.requestId(), UUID.randomUUID().toString(), VALID_JPEG_SHA);
        jdbc.update("""
                UPDATE smart_snap_analysis_requests
                SET lease_expires_at = DATE_SUB(UTC_TIMESTAMP(), INTERVAL 10 SECOND)
                WHERE request_id = ?
                """, reservation.requestId());

        int recoveredCredits = expiredReservationRecovery.recoverExpiredReservations();
        assertEquals(1, recoveredCredits);
        assertEquals(10, creditService.getCreditSummary(101L).remainingCredits());

        var storeAfterRestart = new AdaptiveProviderBudgetStore(jdbc, objectMapper, hybridProperties);
        int recoveredSlots = storeAfterRestart.recoverStaleDispatches();
        assertEquals(1, recoveredSlots);

        Integer activeConc = jdbc.queryForObject(
                "SELECT active_concurrency FROM smart_snap_provider_usage_windows WHERE scope_type = 'CONCURRENCY_GUARD' AND scope_key = 'GLOBAL'",
                Integer.class);
        assertEquals(1, activeConc);

        String dispatchOutcome = jdbc.queryForObject(
                "SELECT dispatch_status FROM smart_snap_provider_dispatches WHERE request_id = ?",
                String.class, reservation.requestId());
        assertEquals("UNCERTAIN", dispatchOutcome);

        // Next request succeeds without being blocked by the crashed process
        var nextResp = orchestrator.analyze(101L, List.of(UUID.randomUUID().toString()),
                buildValidRequest("Omachi 80g", null, UUID.randomUUID().toString()));
        assertEquals(9, nextResp.creditsRemaining());
    }

    @Test
    void scenario7_lateResponseAfterLeaseExpiryReleasesCreditAndNeverRefundsProviderQuota() {
        var shortLeaseCreditProps = new SmartSnapCreditProperties(true, 1, 50, 50, 100, true);
        var shortLeaseCreditService = new SmartSnapCreditService(creditRepository, shortLeaseCreditProps);
        var store = new AdaptiveProviderBudgetStore(jdbc, objectMapper, hybridProperties);
        var guard = new ProviderBudgetGuard(store, hybridProperties, Clock.systemUTC());
        var slowProvider = new FakeGeminiProvider("gemini-3.5-flash-lite") {
            @Override
            public ProviderResult analyze(ProviderRequest request) {
                try {
                    Thread.sleep(1600L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                return super.analyze(request);
            }
        };
        var slowOrch = new HybridAnalysisOrchestrator(
                hybridProperties, shortLeaseCreditService, new ProcessingConsentService(), new CloudPrivacySanitizer(),
                guard, slowProvider, new StructuredResponseValidator(objectMapper), objectMapper
        );

        var ex = assertThrows(SmartSnapHybridException.class, () ->
                slowOrch.analyze(101L, List.of(UUID.randomUUID().toString()),
                        buildValidRequest("Vinamilk 180ml", null, UUID.randomUUID().toString())));
        assertEquals("LEASE_EXPIRED_LATE_RESPONSE", ex.errorCode());

        // User credit MUST be released back to 10
        assertEquals(10, creditService.getCreditSummary(101L).remainingCredits());
        // Provider RPM/RPD quota MUST NEVER be refunded
        assertEquals(1, guard.currentSnapshot(101L).projectDayCount());
        assertEquals(0, guard.currentSnapshot(101L).activeConcurrency());
    }

    @Test
    void scenario8AndRealProviderHarness_crossAccountIsolationAndMockHttpGeminiGateway() throws Exception {
        // Cross-account isolation: same Idempotency-Key belongs independently to user 101 and user 102
        String sharedIdemKey = UUID.randomUUID().toString();
        var r101 = orchestrator.analyze(101L, List.of(sharedIdemKey),
                buildValidRequest("Vinamilk 180ml", null, UUID.randomUUID().toString()));
        var r102 = orchestrator.analyze(102L, List.of(sharedIdemKey),
                buildValidRequest("Omachi 80g", null, UUID.randomUUID().toString()));
        assertNotEquals(r101.requestId(), r102.requestId());
        assertEquals("Vinamilk", r101.structuredOutput().brand());
        assertEquals("Omachi", r102.structuredOutput().brand());

        // Ownership guard: snap owned by user 101 blocks user 102
        String snapUuid101 = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO snaps (user_id, client_uuid, scan_type, status)
                VALUES (101, ?, 'PRODUCT', 'NEED_CONFIRMATION')
                """, snapUuid101);
        var hijackedReq = buildValidRequest("Omachi 80g", null, snapUuid101);
        var ownerEx = assertThrows(SmartSnapHybridException.class, () ->
                orchestrator.analyze(102L, List.of(UUID.randomUUID().toString()), hijackedReq));
        assertEquals("DRAFT_OWNERSHIP_VIOLATION", ownerEx.errorCode());

        // Real ProviderMode.GEMINI against local loopback Mock HTTP Server (never hits real Google)
        AtomicInteger mockHttpCalls = new AtomicInteger(0);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/v1beta/models/gemini-3.5-flash-lite:generateContent", exchange -> {
                if (mockHttpCalls.incrementAndGet() > 1) {
                    exchange.sendResponseHeaders(503, -1);
                    exchange.close();
                    return;
                }
                String apiKeyHeader = exchange.getRequestHeaders().getFirst("x-goog-api-key");
                assertEquals("AIzaLocalMockTestKeyOnly", apiKeyHeader);
                String body = """
                        {
                          "candidates": [{
                            "finishReason": "STOP",
                            "content": {
                              "parts": [{
                                "text": "{\\"productName\\":\\"Sữa chua uống Probi 65ml\\",\\"brand\\":\\"Probi\\",\\"variant\\":\\"Ít đường\\",\\"packageSize\\":\\"65\\",\\"packageUnit\\":\\"ml\\",\\"observedText\\":[\\"PROBI\\",\\"65ml\\"],\\"productCategoryHint\\":\\"Ăn uống\\",\\"visiblePriceEvidence\\":null,\\"evidence\\":[\\"Nhãn chai Probi 65ml\\"],\\"uncertainty\\":[\\"Không thấy giá\\"],\\"warnings\\":[]}"
                              }]
                            }
                          }],
                          "usageMetadata": {
                            "promptTokenCount": 420,
                            "candidatesTokenCount": 85,
                            "thoughtsTokenCount": 15
                          }
                        }
                        """;
                byte[] respBytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, respBytes.length);
                try (var os = exchange.getResponseBody()) {
                    os.write(respBytes);
                }
            });
            server.start();
            int port = server.getAddress().getPort();

            var geminiMockProps = new SmartSnapHybridProperties(
                    true,
                    SmartSnapHybridProperties.ProviderMode.GEMINI,
                    false,
                    "gemini-3.5-flash-lite",
                    "AIzaLocalMockTestKeyOnly",
                    "http://127.0.0.1:" + port,
                    2000,
                    5000,
                    1048576,
                    1024,
                    1200,
                    15,
                    250_000L,
                    500,
                    2,
                    5,
                    20,
                    60,
                    false,
                    "",
                    "minimal",
                    "America/Los_Angeles",
                    "2026-12-v1",
                    true,
                    true,
                    true,
                    true
            );
            assertTrue(geminiMockProps.isRealProviderConfigured());
            var geminiStore = new AdaptiveProviderBudgetStore(jdbc, objectMapper, geminiMockProps);
            var geminiGuard = new ProviderBudgetGuard(geminiStore, geminiMockProps, Clock.systemUTC());
            var geminiProvider = new GeminiDeepAnalysisProvider(
                    geminiMockProps,
                    objectMapper,
                    HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()
            );
            var geminiOrch = new HybridAnalysisOrchestrator(
                    geminiMockProps, creditService, new ProcessingConsentService(), new CloudPrivacySanitizer(),
                    geminiGuard, geminiProvider, new StructuredResponseValidator(objectMapper), objectMapper
            );

            jdbc.update("""
                    INSERT INTO wallets(user_id,name,kind,opening_balance)
                    VALUES (101,'QA A','CASH',500000),(102,'QA B','CASH',700000)
                    """);
            var beforeA = safetySnapshot(101, geminiGuard);
            var beforeB = safetySnapshot(102, geminiGuard);
            var reviewedCrop = buildValidRequest(null, null, UUID.randomUUID().toString());
            var approvalError = assertThrows(SmartSnapHybridException.class, () ->
                    geminiOrch.analyze(102L, List.of(UUID.randomUUID().toString()), reviewedCrop));
            assertEquals("CROP_NOT_APPROVED_FOR_REAL_PROVIDER", approvalError.errorCode());
            assertEquals(0, mockHttpCalls.get());
            org.springframework.test.util.ReflectionTestUtils.setField(geminiOrch, "approvedQaCropSha256", VALID_JPEG_SHA);
            var geminiResp = geminiOrch.analyze(102L, List.of(UUID.randomUUID().toString()), reviewedCrop);
            assertEquals("GEMINI", geminiResp.providerType());
            assertEquals("Probi", geminiResp.structuredOutput().brand());
            assertEquals("65", geminiResp.structuredOutput().packageSize());
            assertEquals(1, mockHttpCalls.get());
            int creditsBefore503 = creditService.getCreditSummary(102L).remainingCredits();
            var unavailable = assertThrows(SmartSnapHybridException.class, () ->
                    geminiOrch.analyze(102L, List.of(UUID.randomUUID().toString()), reviewedCrop));
            assertEquals("GEMINI_SERVICE_UNAVAILABLE", unavailable.errorCode());
            assertEquals(2, mockHttpCalls.get());
            assertEquals(creditsBefore503, creditService.getCreditSummary(102L).remainingCredits());
            assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM smart_snap_provider_dispatches
                    WHERE user_id = 102 AND http_status = 503 AND outcome_code = 'GEMINI_SERVICE_UNAVAILABLE'
                    """, Integer.class));
            var afterA = safetySnapshot(101, geminiGuard);
            var afterB = safetySnapshot(102, geminiGuard);
            for (String field : List.of("transactions", "walletOpeningBalance")) {
                assertEquals(beforeA.get(field), afterA.get(field));
                assertEquals(beforeB.get(field), afterB.get(field));
            }
            for (String field : List.of("credits", "dispatches", "consents", "accountReservations")) {
                assertEquals(beforeA.get(field), afterA.get(field));
            }
            assertEquals((int) beforeB.get("credits") - 1, afterB.get("credits"));
            assertEquals((int) beforeB.get("dispatches") + 2, afterB.get("dispatches"));
            assertEquals((int) beforeB.get("consents") + 2, afterB.get("consents"));
            assertEquals((int) beforeB.get("accountReservations") + 2, afterB.get("accountReservations"));
            assertEquals((int) beforeB.get("projectReservations") + 2, afterB.get("projectReservations"));
            System.out.println("GATE3D2_SNAPSHOT " + objectMapper.writeValueAsString(java.util.Map.of(
                    "mode", "MOCK", "beforeA", beforeA, "afterA", afterA, "beforeB", beforeB, "afterB", afterB)));
        } finally {
            server.stop(0);
        }
    }

    private java.util.Map<String, Object> safetySnapshot(long userId, ProviderBudgetGuard budget) {
        var quota = budget.currentSnapshot(userId);
        return java.util.Map.of(
                "transactions", jdbc.queryForObject("SELECT COUNT(*) FROM transactions WHERE user_id = ?", Integer.class, userId),
                "walletOpeningBalance", jdbc.queryForObject("SELECT SUM(opening_balance) FROM wallets WHERE user_id = ?", Long.class, userId),
                "credits", creditService.getCreditSummary(userId).remainingCredits(),
                "dispatches", jdbc.queryForObject("SELECT COUNT(*) FROM smart_snap_provider_dispatches WHERE user_id = ?", Integer.class, userId),
                "consents", jdbc.queryForObject("SELECT COUNT(*) FROM smart_snap_processing_consents WHERE user_id = ?", Integer.class, userId),
                "accountReservations", quota.accountDayCount(),
                "projectReservations", quota.projectDayCount());
    }

    private static void executeUncommentedSql(Connection conn, Path path) throws Exception {
        String content = Files.readString(path);
        int start = content.indexOf("/*");
        int end = content.lastIndexOf("*/");
        assertTrue(start >= 0 && end > start, "Proposed migration SQL must be wrapped in /* ... */: " + path);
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
