package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.qa.QaMariaDbSupport;
import com.moneylens.backend.smartsnap.credit.SmartSnapAnalysisMode;
import com.moneylens.backend.smartsnap.credit.SmartSnapEntitlementInitializer;
import com.moneylens.backend.smartsnap.credit.SmartSnapRequestFingerprint;
import com.moneylens.backend.smartsnap.credit.SmartSnapRequestStatus;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeRequest;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeResponse;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridStatusResponse;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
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

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in controlled real Google Gemini smoke test (SS-03 V2.2).
 * - Strictly bounded to 2 real Gemini API calls (<= 3 max limit).
 * - Runs against ephemeral MariaDB 10.4.32 Testcontainer; never touches port 3306 or live moneylens_db.
 * - Reads MONEYLENS_GEMINI_API_KEY from environment and NEVER logs or prints its value.
 */
@EnabledIfSystemProperty(named = "moneylens.mariadb.qa", matches = "true")
@EnabledIfSystemProperty(named = "moneylens.real.gemini.smoke", matches = "true")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-qa",
        "spring.sql.init.mode=never",
        "moneylens.smartsnap.credits.enabled=true",
        "moneylens.smartsnap.credits.lease-seconds=60",
        "moneylens.smartsnap.credits.gemini-configured=true",
        "moneylens.smartsnap.hybrid.enabled=true",
        "moneylens.smartsnap.hybrid.provider-mode=GEMINI",
        "moneylens.smartsnap.hybrid.api-key=${MONEYLENS_GEMINI_API_KEY:}",
        "moneylens.smartsnap.hybrid.kill-switch-active=false",
        "moneylens.smartsnap.hybrid.model-name=gemini-3.5-flash-lite",
        "moneylens.smartsnap.hybrid.thinking-level=minimal",
        "moneylens.smartsnap.hybrid.base-url=https://generativelanguage.googleapis.com",
        "moneylens.smartsnap.hybrid.rpd-reset-zone=America/Los_Angeles",
        "moneylens.smartsnap.hybrid.privacy-notice-version=2026-12-v1",
        "moneylens.smartsnap.hybrid.free-tier-and-billing-verified=true",
        "moneylens.smartsnap.hybrid.quota-verified=true",
        "moneylens.smartsnap.hybrid.privacy-policy-accepted=true",
        "moneylens.smartsnap.hybrid.project-rpm-limit=10",
        "moneylens.smartsnap.hybrid.project-tpm-limit=150000",
        "moneylens.smartsnap.hybrid.project-rpd-limit=200",
        "moneylens.smartsnap.hybrid.max-concurrent-calls=2",
        "moneylens.smartsnap.hybrid.per-account-minute-limit=4",
        "moneylens.smartsnap.hybrid.per-account-daily-limit=15"
})
@Import(SmartSnapRealGeminiSmokeTest.QaDataSourceConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SmartSnapRealGeminiSmokeTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    static final Path CREDIT_DDL = Path.of("docs/migrations/smart-snap-credits/smart-snap-credits.up.sql.proposed");
    static final Path TX_LINK_DDL = Path.of("docs/migrations/smart-snap-tx-link/smart-snap-tx-link.up.sql.proposed");
    static final Path HYBRID_UP_DDL = Path.of("docs/migrations/smart-snap-hybrid-ai/smart-snap-hybrid-ai.up.sql.proposed");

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
    @Autowired HybridAnalysisOrchestrator orchestrator;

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
    void controlledRealGeminiSmokeTest_maxTwoCalls() throws Exception {
        String envKey = System.getenv("MONEYLENS_GEMINI_API_KEY");
        assertTrue(envKey != null && !envKey.isBlank(), "MONEYLENS_GEMINI_API_KEY must be present in environment");

        jdbc.update("DELETE FROM smart_snap_provider_usage_windows");
        jdbc.update("DELETE FROM smart_snap_provider_dispatches");
        jdbc.update("DELETE FROM smart_snap_processing_consents");
        jdbc.update("DELETE FROM smart_snap_analysis_requests");
        jdbc.update("DELETE FROM snaps");
        jdbc.update("DELETE FROM users");
        jdbc.update("""
                INSERT INTO users (user_id, full_name, email, password_hash, account_status)
                VALUES (101, 'SS03 V2.2 QA User', 'ss03qa@example.com', 'hash', 'ACTIVE')
                """);
        initializer.initializeForUser(101L);

        HybridStatusResponse status = orchestrator.getStatus(101L);
        assertTrue(status.hybridEnabled(), "hybridEnabled should be true");
        assertTrue(status.providerReady(), "providerReady should be true");
        assertEquals("GEMINI", status.providerType());
        assertEquals("gemini-3.5-flash-lite", status.modelName());
        assertFalse(status.killSwitchActive());

        // Call 1/1 (strictly within <= 3 total session calls): Vinamilk 180ml it duong
        HybridAnalyzeResponse resp1 = runSingleSmokeCall(
                "VINAMILK 100%",
                "SUA TUOI IT DUONG 180ML",
                "8934673100180",
                "Vinamilk 180ml it duong",
                "8934673100180"
        );
        assertEquals(SmartSnapRequestStatus.SUCCEEDED, resp1.requestStatus());
        assertEquals("GEMINI", resp1.providerType());
        assertNotNull(resp1.structuredOutput());
        assertNotNull(resp1.structuredOutput().productName());
        assertFalse(resp1.structuredOutput().productName().isBlank());

        Integer projectDayCalls = jdbc.queryForObject(
                "SELECT SUM(request_count) FROM smart_snap_provider_usage_windows WHERE scope_type = 'PROJECT_DAY'",
                Integer.class);
        assertEquals(1, projectDayCalls, "Strictly 1 real Gemini call must be recorded");
    }

    private HybridAnalyzeResponse runSingleSmokeCall(
            String line1,
            String line2,
            String line3,
            String ocrHint,
            String barcodeHint
    ) throws Exception {
        byte[] jpegBytes = createProductLabelJpeg(line1, line2, line3);
        String b64 = Base64.getEncoder().encodeToString(jpegBytes);
        String sha = SmartSnapRequestFingerprint.sha256Hex(jpegBytes);

        HybridAnalyzeRequest req = new HybridAnalyzeRequest(
                SmartSnapAnalysisMode.DEEP_OBJECT,
                b64,
                ocrHint,
                barcodeHint,
                new HybridAnalyzeRequest.CloudConsentAttestation(
                        true, true, true, true, true, false,
                        "2026-12-v1",
                        sha
                ),
                UUID.randomUUID().toString()
        );

        HybridAnalyzeResponse resp = orchestrator.analyze(101L, List.of(UUID.randomUUID().toString()), req);
        Map<String, Object> dispatch = jdbc.queryForMap(
                "SELECT dispatch_status, actual_input_tokens, actual_output_tokens, latency_ms FROM smart_snap_provider_dispatches WHERE request_id = ?",
                resp.requestId());
        assertEquals("SUCCEEDED", dispatch.get("dispatch_status"));
        assertTrue(((Number) dispatch.get("actual_input_tokens")).intValue() > 0);
        assertTrue(((Number) dispatch.get("actual_output_tokens")).intValue() > 0);

        System.out.printf(
                "[REAL_GEMINI_SMOKE] requestId=%s provider=%s model=%s product='%s' brand='%s' size='%s' inTokens=%s outTokens=%s latencyMs=%s%n",
                resp.requestId(),
                resp.providerType(),
                resp.modelName(),
                resp.structuredOutput().productName(),
                resp.structuredOutput().brand(),
                resp.structuredOutput().packageSize(),
                dispatch.get("actual_input_tokens"),
                dispatch.get("actual_output_tokens"),
                dispatch.get("latency_ms")
        );
        return resp;
    }

    private static byte[] createProductLabelJpeg(String line1, String line2, String line3) throws Exception {
        BufferedImage img = new BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 320, 180);
        g.setColor(new Color(240, 244, 248));
        g.fillRect(16, 16, 288, 148);
        g.setColor(Color.BLACK);
        g.setFont(new Font("SansSerif", Font.BOLD, 20));
        g.drawString(line1, 30, 58);
        g.setFont(new Font("SansSerif", Font.PLAIN, 16));
        g.drawString(line2, 30, 96);
        g.setFont(new Font("Monospaced", Font.PLAIN, 14));
        g.drawString(line3, 30, 134);
        g.dispose();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(img, "jpg", baos));
        return baos.toByteArray();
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
