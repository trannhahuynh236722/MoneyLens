package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.credit.SmartSnapAnalysisMode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

public interface ProviderBudgetStore {

    BudgetSnapshot readSnapshot(long userId, Instant now);

    ReservationAttempt tryReserve(
            long userId,
            int estimatedTokens,
            SmartSnapHybridProperties properties,
            Instant now
    );

    void finishDispatch(
            long userId,
            Instant reservedAt,
            int estimatedTokens,
            Integer actualTotalTokens,
            boolean rateLimited429,
            int cooldownSecondsOn429,
            Instant completedAt
    );

    void recordDispatchPreState(DispatchPreStateRecord record);

    void recordDispatchAudit(DispatchAuditRecord record);

    void recordConsentAttestation(ConsentAuditRecord record);

    int recoverStaleDispatches();

    void verifyDraftOwnershipIfPresent(long userId, String clientRequestId);

    record BudgetSnapshot(
            int projectMinuteCount,
            long projectMinuteTokens,
            int projectDayCount,
            int accountMinuteCount,
            int accountDayCount,
            int activeConcurrency,
            Instant cooldownUntil
    ) {}

    record ReservationAttempt(
            boolean granted,
            String rejectionCode,
            String rejectionMessage,
            Integer retryAfterSeconds,
            BudgetSnapshot snapshotAfter
    ) {}

    record DispatchPreStateRecord(
            long userId,
            long requestId,
            String clientRequestId,
            String providerType,
            String modelName,
            SmartSnapAnalysisMode mode,
            String sanitizedImageSha256,
            int sanitizedImageBytes,
            int estimatedInputTokens,
            int leaseSeconds
    ) {}

    record DispatchAuditRecord(
            long userId,
            long requestId,
            String clientRequestId,
            String providerType,
            String modelName,
            SmartSnapAnalysisMode mode,
            String sanitizedImageSha256,
            int sanitizedImageBytes,
            int estimatedInputTokens,
            Integer actualInputTokens,
            Integer actualOutputTokens,
            Integer httpStatus,
            String dispatchStatus,
            String outcomeCode,
            long latencyMs
    ) {}

    record ConsentAuditRecord(
            long userId,
            long requestId,
            String clientRequestId,
            String cropSha256,
            String privacyNoticeVersion,
            boolean age18Confirmed,
            boolean cropPreviewConfirmed,
            boolean privacyNoticeAcknowledged
    ) {}
}

@Component
class AdaptiveProviderBudgetStore implements ProviderBudgetStore {

    private static final DateTimeFormatter MINUTE_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmm").withZone(ZoneOffset.UTC);
    private static final String CONCURRENCY_SCOPE_KEY = "GLOBAL";

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final SmartSnapHybridProperties properties;
    private final TransactionTemplate readCommittedTx;
    private final Path fileBackupPath;
    private volatile Boolean hybridTablesConfirmed;

    @org.springframework.beans.factory.annotation.Value("${moneylens.smartsnap.hybrid.require-durable-consent-audit:true}")
    private boolean requireDurableConsentAudit = true;

    // Synchronizes pre-transaction autocommit row creation so InnoDB never holds INSERT IGNORE S-locks inside FOR UPDATE transactions.
    private final Object dbRowInitLock = new Object();

    // Fallback synchronized in-memory / file-persisted state ONLY for FAKE_QA unit tests without DB tables.
    // Real ProviderMode.GEMINI MUST NEVER fall back to in-memory or file storage.
    private final Object lock = new Object();
    private PersistentState memoryState = new PersistentState();
    private boolean fileLoaded = false;

    public AdaptiveProviderBudgetStore(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            SmartSnapHybridProperties properties
    ) {
        this(jdbcTemplate, objectMapper, properties, null);
    }

    @Autowired
    public AdaptiveProviderBudgetStore(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            SmartSnapHybridProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
        if (transactionManager != null) {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            this.readCommittedTx = template;
        } else {
            this.readCommittedTx = null;
        }
        String path = properties.budgetStoreFile();
        this.fileBackupPath = (path == null || path.isBlank()) ? null : Path.of(path);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        try {
            if (properties.enabled() && hasHybridTables()) {
                recoverStaleDispatches();
            }
        } catch (Exception ignored) {
            // Startup check remains resilient when hybrid feature is disabled or pre-migration.
        }
    }

    @Override
    @Transactional(readOnly = true)
    public BudgetSnapshot readSnapshot(long userId, Instant now) {
        if (hasHybridTables()) {
            return readSnapshotFromDb(userId, now);
        }
        if (isStrictGeminiPersistence()) {
            return new BudgetSnapshot(0, 0L, 0, 0, 0, 0, null);
        }
        synchronized (lock) {
            ensureFileLoadedLocked();
            pruneExpiredWindowsLocked(now);
            return buildMemorySnapshotLocked(userId, now);
        }
    }

    @Override
    public ReservationAttempt tryReserve(
            long userId,
            int estimatedTokens,
            SmartSnapHybridProperties props,
            Instant now
    ) {
        if (hasHybridTables()) {
            synchronized (dbRowInitLock) {
                ensureReserveRowsPreTx(userId, props, now);
            }
            if (readCommittedTx != null) {
                return readCommittedTx.execute(status -> tryReserveInDb(userId, estimatedTokens, props, now));
            }
            return tryReserveInDb(userId, estimatedTokens, props, now);
        }
        if (isStrictGeminiPersistence()) {
            throw new SmartSnapHybridException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "HYBRID_DB_PERSISTENCE_UNAVAILABLE",
                    "Real Gemini provider requires deployed MariaDB hybrid persistence tables"
            );
        }
        synchronized (lock) {
            ensureFileLoadedLocked();
            pruneExpiredWindowsLocked(now);
            ReservationAttempt attempt = tryReserveInMemoryLocked(userId, estimatedTokens, props, now);
            if (attempt.granted()) {
                persistFileLocked();
            }
            return attempt;
        }
    }

    @Override
    public void finishDispatch(
            long userId,
            Instant reservedAt,
            int estimatedTokens,
            Integer actualTotalTokens,
            boolean rateLimited429,
            int cooldownSecondsOn429,
            Instant completedAt
    ) {
        if (hasHybridTables()) {
            if (readCommittedTx != null) {
                readCommittedTx.executeWithoutResult(status -> finishDispatchInDb(
                        userId, reservedAt, estimatedTokens, actualTotalTokens, rateLimited429, cooldownSecondsOn429, completedAt
                ));
            } else {
                finishDispatchInDb(userId, reservedAt, estimatedTokens, actualTotalTokens, rateLimited429, cooldownSecondsOn429, completedAt);
            }
            return;
        }
        if (isStrictGeminiPersistence()) {
            throw new SmartSnapHybridException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "HYBRID_DB_PERSISTENCE_UNAVAILABLE",
                    "Real Gemini provider requires deployed MariaDB hybrid persistence tables"
            );
        }
        synchronized (lock) {
            ensureFileLoadedLocked();
            memoryState.activeConcurrency = Math.max(0, memoryState.activeConcurrency - 1);
            if (actualTotalTokens != null && actualTotalTokens > estimatedTokens) {
                String pMin = MINUTE_FMT.format(reservedAt);
                WindowBucket b = memoryState.projectMinutes.get(pMin);
                if (b != null) {
                    b.tokenCount += (actualTotalTokens - estimatedTokens);
                }
            }
            if (rateLimited429) {
                Instant until = completedAt.plusSeconds(Math.max(1, cooldownSecondsOn429));
                if (memoryState.cooldownUntilEpochMs == null || until.toEpochMilli() > memoryState.cooldownUntilEpochMs) {
                    memoryState.cooldownUntilEpochMs = until.toEpochMilli();
                }
            }
            persistFileLocked();
        }
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void recordDispatchPreState(DispatchPreStateRecord record) {
        if (!hasHybridTables()) {
            if (isStrictGeminiPersistence()) {
                throw new SmartSnapHybridException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "HYBRID_DB_PERSISTENCE_UNAVAILABLE",
                        "Real Gemini provider requires durable pre-dispatch table persistence"
                );
            }
            return;
        }
        int rows = jdbcTemplate.update("""
                INSERT INTO smart_snap_provider_dispatches
                    (user_id, request_id, client_request_id, provider_type, model_name, analysis_mode,
                     sanitized_image_sha256, sanitized_image_bytes, estimated_input_tokens,
                     dispatch_status, lease_expires_at, outcome_code, latency_ms)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'DISPATCHING', DATE_ADD(UTC_TIMESTAMP(), INTERVAL ? SECOND), 'DISPATCHING', 0)
                """,
                record.userId(),
                record.requestId(),
                record.clientRequestId(),
                record.providerType(),
                record.modelName(),
                record.mode().name(),
                record.sanitizedImageSha256(),
                record.sanitizedImageBytes(),
                record.estimatedInputTokens(),
                Math.max(15, record.leaseSeconds())
        );
        if (rows != 1) {
            throw new IllegalStateException("Failed to record durable pre-dispatch state");
        }
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void recordDispatchAudit(DispatchAuditRecord record) {
        if (!hasHybridTables()) {
            if (isStrictGeminiPersistence()) {
                throw new SmartSnapHybridException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "HYBRID_DB_PERSISTENCE_UNAVAILABLE",
                        "Real Gemini provider requires durable dispatch audit table persistence"
                );
            }
            return;
        }
        jdbcTemplate.update("""
                INSERT INTO smart_snap_provider_dispatches
                    (user_id, request_id, client_request_id, provider_type, model_name, analysis_mode,
                     sanitized_image_sha256, sanitized_image_bytes, estimated_input_tokens,
                     actual_input_tokens, actual_output_tokens, http_status, dispatch_status,
                     lease_expires_at, outcome_code, latency_ms)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, UTC_TIMESTAMP(), ?, ?)
                ON DUPLICATE KEY UPDATE
                    dispatch_status = VALUES(dispatch_status),
                    outcome_code = VALUES(outcome_code),
                    http_status = VALUES(http_status),
                    actual_input_tokens = VALUES(actual_input_tokens),
                    actual_output_tokens = VALUES(actual_output_tokens),
                    latency_ms = VALUES(latency_ms)
                """,
                record.userId(),
                record.requestId(),
                record.clientRequestId(),
                record.providerType(),
                record.modelName(),
                record.mode().name(),
                record.sanitizedImageSha256(),
                record.sanitizedImageBytes(),
                record.estimatedInputTokens(),
                record.actualInputTokens(),
                record.actualOutputTokens(),
                record.httpStatus(),
                record.dispatchStatus(),
                record.outcomeCode(),
                record.latencyMs()
        );
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void recordConsentAttestation(ConsentAuditRecord record) {
        if (!hasHybridTables()) {
            if (isStrictGeminiPersistence()) {
                throw new SmartSnapHybridException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "HYBRID_DB_PERSISTENCE_UNAVAILABLE",
                        "Real Gemini provider requires durable consent audit persistence"
                );
            }
            return;
        }
        int rows = jdbcTemplate.update("""
                INSERT IGNORE INTO smart_snap_processing_consents
                    (user_id, request_id, client_request_id, crop_sha256, privacy_notice_version,
                     consent_purpose, age_18_confirmed, crop_preview_confirmed,
                     privacy_notice_acknowledged, training_consent_separate)
                VALUES (?, ?, ?, ?, ?, 'CLOUD_GEMINI_RECOGNITION', ?, ?, ?, 0)
                """,
                record.userId(),
                record.requestId(),
                record.clientRequestId(),
                record.cropSha256(),
                record.privacyNoticeVersion(),
                record.age18Confirmed() ? 1 : 0,
                record.cropPreviewConfirmed() ? 1 : 0,
                record.privacyNoticeAcknowledged() ? 1 : 0
        );
        if (rows < 0) {
            throw new IllegalStateException("Consent audit insert failed");
        }
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int recoverStaleDispatches() {
        if (!hasHybridTables()) {
            return 0;
        }
        ensureWindowRow("CONCURRENCY_GUARD", CONCURRENCY_SCOPE_KEY);
        lockWindowRow("CONCURRENCY_GUARD", CONCURRENCY_SCOPE_KEY);
        return reclaimExpiredDispatchesLocked();
    }

    @Override
    @Transactional(readOnly = true)
    public void verifyDraftOwnershipIfPresent(long userId, String clientRequestId) {
        if (clientRequestId == null || clientRequestId.isBlank()) {
            return;
        }
        try {
            Integer snapsExists = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*)
                    FROM information_schema.tables
                    WHERE table_schema = DATABASE()
                      AND table_name = 'snaps'
                    """, Integer.class);
            if (snapsExists == null || snapsExists != 1) {
                return;
            }
            var owners = jdbcTemplate.query("""
                    SELECT user_id
                    FROM snaps
                    WHERE client_uuid = ?
                    """, (rs, rowNum) -> rs.getLong("user_id"), clientRequestId.trim());
            for (Long ownerId : owners) {
                if (ownerId != null && ownerId != userId) {
                    throw new SmartSnapHybridException(
                            HttpStatus.FORBIDDEN,
                            "DRAFT_OWNERSHIP_VIOLATION",
                            "Scan draft does not belong to authenticated user"
                    );
                }
            }
        } catch (SmartSnapHybridException ex) {
            throw ex;
        } catch (Exception ignored) {
            // If snaps.client_uuid is not yet present on pre-SS02P schemas, skip optional snaps lookup cleanly.
        }
    }

    private boolean isRealGeminiMode() {
        return properties.providerMode() == SmartSnapHybridProperties.ProviderMode.GEMINI;
    }

    /**
     * Fail-closed durable persistence enforcement for real Gemini mode.
     * Production default keeps this ON. Local dev may set
     * moneylens.smartsnap.hybrid.require-durable-consent-audit=false to fall back to
     * in-memory/file budget + skip consent/dispatch audit rows when hybrid tables are unavailable.
     */
    private boolean isStrictGeminiPersistence() {
        return isRealGeminiMode() && requireDurableConsentAudit;
    }

    private void ensureHybridTablesExist() {
        try {
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS smart_snap_provider_usage_windows (
                        window_id BIGINT NOT NULL AUTO_INCREMENT,
                        scope_type VARCHAR(30) NOT NULL,
                        scope_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        request_count INT NOT NULL DEFAULT 0,
                        token_count BIGINT NOT NULL DEFAULT 0,
                        active_concurrency INT NOT NULL DEFAULT 0,
                        cooldown_until DATETIME DEFAULT NULL,
                        updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP() ON UPDATE CURRENT_TIMESTAMP(),
                        PRIMARY KEY (window_id),
                        UNIQUE KEY uq_ss_usage_scope (scope_type, scope_key)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
                    """);
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS smart_snap_provider_dispatches (
                        dispatch_id BIGINT NOT NULL AUTO_INCREMENT,
                        user_id BIGINT NOT NULL,
                        request_id BIGINT NOT NULL,
                        client_request_id VARCHAR(64) DEFAULT NULL,
                        provider_type VARCHAR(40) NOT NULL,
                        model_name VARCHAR(100) NOT NULL,
                        analysis_mode VARCHAR(40) NOT NULL,
                        sanitized_image_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        sanitized_image_bytes INT NOT NULL,
                        estimated_input_tokens INT NOT NULL DEFAULT 0,
                        actual_input_tokens INT DEFAULT NULL,
                        actual_output_tokens INT DEFAULT NULL,
                        http_status INT DEFAULT NULL,
                        dispatch_status VARCHAR(30) NOT NULL DEFAULT 'DISPATCHING',
                        lease_expires_at DATETIME NOT NULL,
                        outcome_code VARCHAR(64) NOT NULL,
                        latency_ms BIGINT NOT NULL DEFAULT 0,
                        created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP(),
                        updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP() ON UPDATE CURRENT_TIMESTAMP(),
                        PRIMARY KEY (dispatch_id),
                        UNIQUE KEY uq_ss_dispatch_request (request_id)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
                    """);
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS smart_snap_processing_consents (
                        consent_id BIGINT NOT NULL AUTO_INCREMENT,
                        user_id BIGINT NOT NULL,
                        request_id BIGINT NOT NULL,
                        client_request_id VARCHAR(64) DEFAULT NULL,
                        crop_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        privacy_notice_version VARCHAR(32) NOT NULL DEFAULT '2026-12-v1',
                        consent_purpose VARCHAR(64) NOT NULL DEFAULT 'CLOUD_GEMINI_RECOGNITION',
                        age_18_confirmed TINYINT(1) NOT NULL,
                        crop_preview_confirmed TINYINT(1) NOT NULL,
                        privacy_notice_acknowledged TINYINT(1) NOT NULL,
                        training_consent_separate TINYINT(1) NOT NULL DEFAULT 0,
                        created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP(),
                        PRIMARY KEY (consent_id),
                        UNIQUE KEY uq_ss_consent_request (request_id)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
                    """);
        } catch (Exception ignored) {}
    }

    private boolean hasHybridTables() {
        if (Boolean.TRUE.equals(hybridTablesConfirmed)) {
            return true;
        }
        ensureHybridTablesExist();
        try {
            Integer count = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*)
                    FROM information_schema.tables
                    WHERE table_schema = DATABASE()
                      AND table_name IN (
                        'smart_snap_provider_usage_windows',
                        'smart_snap_provider_dispatches',
                        'smart_snap_processing_consents'
                      )
                    """, Integer.class);
            boolean available = count != null && count == 3;
            if (available) {
                hybridTablesConfirmed = true;
            }
            return available;
        } catch (Exception ex) {
            if (isStrictGeminiPersistence()) {
                throw new SmartSnapHybridException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "HYBRID_DB_PERSISTENCE_UNAVAILABLE",
                        "Failed to verify MariaDB hybrid persistence tables"
                );
            }
            return false;
        }
    }

    private String formatDayKey(Instant now, SmartSnapHybridProperties props) {
        ZoneId zone = props.resolveRpdResetZoneId();
        return DateTimeFormatter.ofPattern("yyyyMMdd").withZone(zone).format(now);
    }

    private BudgetSnapshot readSnapshotFromDb(long userId, Instant now) {
        String pMin = MINUTE_FMT.format(now);
        String pDay = formatDayKey(now, properties);
        String aMin = userId + ":" + pMin;
        String aDay = userId + ":" + pDay;

        WindowRow pMinRow = findWindowRow("PROJECT_MINUTE", pMin);
        WindowRow pDayRow = findWindowRow("PROJECT_DAY", pDay);
        WindowRow aMinRow = findWindowRow("ACCOUNT_MINUTE", aMin);
        WindowRow aDayRow = findWindowRow("ACCOUNT_DAY", aDay);
        WindowRow guardRow = findWindowRow("CONCURRENCY_GUARD", CONCURRENCY_SCOPE_KEY);

        Instant cooldown = (guardRow != null && guardRow.cooldownUntil != null && guardRow.cooldownUntil.isAfter(now))
                ? guardRow.cooldownUntil
                : null;
        return new BudgetSnapshot(
                pMinRow == null ? 0 : pMinRow.requestCount,
                pMinRow == null ? 0L : pMinRow.tokenCount,
                pDayRow == null ? 0 : pDayRow.requestCount,
                aMinRow == null ? 0 : aMinRow.requestCount,
                aDayRow == null ? 0 : aDayRow.requestCount,
                guardRow == null ? 0 : guardRow.activeConcurrency,
                cooldown
        );
    }

    private ReservationAttempt tryReserveInDb(
            long userId,
            int estimatedTokens,
            SmartSnapHybridProperties props,
            Instant now
    ) {
        String pMin = MINUTE_FMT.format(now);
        String pDay = formatDayKey(now, props);
        String aMin = userId + ":" + pMin;
        String aDay = userId + ":" + pDay;

        WindowRow guard = lockOrCreateWindowRow("CONCURRENCY_GUARD", CONCURRENCY_SCOPE_KEY);
        int reclaimed = reclaimExpiredDispatchesLocked();
        if (reclaimed > 0) {
            guard = lockWindowRow("CONCURRENCY_GUARD", CONCURRENCY_SCOPE_KEY);
        }
        WindowRow pMinRow = lockOrCreateWindowRow("PROJECT_MINUTE", pMin);
        WindowRow pDayRow = lockOrCreateWindowRow("PROJECT_DAY", pDay);
        WindowRow aMinRow = lockOrCreateWindowRow("ACCOUNT_MINUTE", aMin);
        WindowRow aDayRow = lockOrCreateWindowRow("ACCOUNT_DAY", aDay);

        int effectiveRpm = props.effectiveProjectRpmLimit();
        long effectiveTpm = props.effectiveProjectTpmLimit();
        int effectiveRpd = props.effectiveProjectRpdLimit();

        if (guard.cooldownUntil != null && guard.cooldownUntil.isAfter(now)) {
            int retrySec = (int) Math.max(1L, guard.cooldownUntil.getEpochSecond() - now.getEpochSecond());
            return new ReservationAttempt(
                    false,
                    "PROVIDER_COOLDOWN_ACTIVE",
                    "AI provider is in cooldown after rate limit; please retry later",
                    retrySec,
                    snapshotFromDbRows(pMinRow, pDayRow, aMinRow, aDayRow, guard, now)
            );
        }
        if (guard.activeConcurrency >= props.maxConcurrentCalls()) {
            return new ReservationAttempt(
                    false,
                    "PROVIDER_CONCURRENCY_LIMIT",
                    "Too many concurrent AI requests; please try again shortly",
                    5,
                    snapshotFromDbRows(pMinRow, pDayRow, aMinRow, aDayRow, guard, now)
            );
        }
        if (pMinRow.requestCount + 1 > effectiveRpm) {
            return new ReservationAttempt(
                    false,
                    "PROJECT_RPM_LIMIT",
                    "Project per-minute Gemini Free Tier limit reached; falling back to local AI",
                    60,
                    snapshotFromDbRows(pMinRow, pDayRow, aMinRow, aDayRow, guard, now)
            );
        }
        if (pMinRow.tokenCount + estimatedTokens > effectiveTpm) {
            return new ReservationAttempt(
                    false,
                    "PROJECT_TPM_LIMIT",
                    "Project per-minute token budget reached; falling back to local AI",
                    60,
                    snapshotFromDbRows(pMinRow, pDayRow, aMinRow, aDayRow, guard, now)
            );
        }
        if (pDayRow.requestCount + 1 > effectiveRpd) {
            return new ReservationAttempt(
                    false,
                    "PROJECT_RPD_LIMIT",
                    "Project daily Gemini Free Tier quota reached (resets Midnight Pacific Time); please use Quick Scan or retry tomorrow",
                    null,
                    snapshotFromDbRows(pMinRow, pDayRow, aMinRow, aDayRow, guard, now)
            );
        }
        if (aMinRow.requestCount + 1 > props.perAccountMinuteLimit()) {
            return new ReservationAttempt(
                    false,
                    "ACCOUNT_MINUTE_LIMIT",
                    "Too many AI requests from this account in 1 minute",
                    60,
                    snapshotFromDbRows(pMinRow, pDayRow, aMinRow, aDayRow, guard, now)
            );
        }
        if (aDayRow.requestCount + 1 > props.perAccountDailyLimit()) {
            return new ReservationAttempt(
                    false,
                    "ACCOUNT_DAILY_LIMIT",
                    "Daily Hybrid AI request limit reached for this account",
                    null,
                    snapshotFromDbRows(pMinRow, pDayRow, aMinRow, aDayRow, guard, now)
            );
        }

        jdbcTemplate.update("""
                UPDATE smart_snap_provider_usage_windows
                SET active_concurrency = active_concurrency + 1
                WHERE scope_type = 'CONCURRENCY_GUARD' AND scope_key = ?
                """, CONCURRENCY_SCOPE_KEY);
        incrementWindow("PROJECT_MINUTE", pMin, 1, estimatedTokens);
        incrementWindow("PROJECT_DAY", pDay, 1, estimatedTokens);
        incrementWindow("ACCOUNT_MINUTE", aMin, 1, estimatedTokens);
        incrementWindow("ACCOUNT_DAY", aDay, 1, estimatedTokens);

        BudgetSnapshot updated = new BudgetSnapshot(
                pMinRow.requestCount + 1,
                pMinRow.tokenCount + estimatedTokens,
                pDayRow.requestCount + 1,
                aMinRow.requestCount + 1,
                aDayRow.requestCount + 1,
                guard.activeConcurrency + 1,
                null
        );
        return new ReservationAttempt(true, null, null, null, updated);
    }

    private int reclaimExpiredDispatchesLocked() {
        int expired = jdbcTemplate.update("""
                UPDATE smart_snap_provider_dispatches
                SET dispatch_status = 'UNCERTAIN',
                    outcome_code = 'DISPATCH_LEASE_EXPIRED_CRASH_RECOVERY'
                WHERE dispatch_status = 'DISPATCHING'
                  AND lease_expires_at <= UTC_TIMESTAMP()
                """);
        if (expired > 0) {
            jdbcTemplate.update("""
                    UPDATE smart_snap_provider_usage_windows
                    SET active_concurrency = GREATEST(0, active_concurrency - ?)
                    WHERE scope_type = 'CONCURRENCY_GUARD' AND scope_key = ?
                    """, expired, CONCURRENCY_SCOPE_KEY);
        }
        return expired;
    }

    private void finishDispatchInDb(
            long userId,
            Instant reservedAt,
            int estimatedTokens,
            Integer actualTotalTokens,
            boolean rateLimited429,
            int cooldownSecondsOn429,
            Instant completedAt
    ) {
        // Lock/update CONCURRENCY_GUARD directly without INSERT IGNORE to avoid InnoDB S-lock -> X-lock deadlocks.
        int updated;
        if (rateLimited429) {
            Instant until = completedAt.plusSeconds(Math.max(1, cooldownSecondsOn429));
            updated = jdbcTemplate.update("""
                    UPDATE smart_snap_provider_usage_windows
                    SET active_concurrency = GREATEST(0, active_concurrency - 1),
                        cooldown_until = CASE
                            WHEN cooldown_until IS NULL OR cooldown_until < ? THEN ?
                            ELSE cooldown_until
                        END
                    WHERE scope_type = 'CONCURRENCY_GUARD' AND scope_key = ?
                    """, Timestamp.from(until), Timestamp.from(until), CONCURRENCY_SCOPE_KEY);
            if (updated == 0) {
                ensureWindowRowIsolated("CONCURRENCY_GUARD", CONCURRENCY_SCOPE_KEY);
                jdbcTemplate.update("""
                        UPDATE smart_snap_provider_usage_windows
                        SET active_concurrency = GREATEST(0, active_concurrency - 1),
                            cooldown_until = CASE
                                WHEN cooldown_until IS NULL OR cooldown_until < ? THEN ?
                                ELSE cooldown_until
                            END
                        WHERE scope_type = 'CONCURRENCY_GUARD' AND scope_key = ?
                        """, Timestamp.from(until), Timestamp.from(until), CONCURRENCY_SCOPE_KEY);
            }
        } else {
            updated = jdbcTemplate.update("""
                    UPDATE smart_snap_provider_usage_windows
                    SET active_concurrency = GREATEST(0, active_concurrency - 1)
                    WHERE scope_type = 'CONCURRENCY_GUARD' AND scope_key = ?
                    """, CONCURRENCY_SCOPE_KEY);
            if (updated == 0) {
                ensureWindowRowIsolated("CONCURRENCY_GUARD", CONCURRENCY_SCOPE_KEY);
                jdbcTemplate.update("""
                        UPDATE smart_snap_provider_usage_windows
                        SET active_concurrency = GREATEST(0, active_concurrency - 1)
                        WHERE scope_type = 'CONCURRENCY_GUARD' AND scope_key = ?
                        """, CONCURRENCY_SCOPE_KEY);
            }
        }
        if (actualTotalTokens != null && actualTotalTokens > estimatedTokens) {
            int delta = actualTotalTokens - estimatedTokens;
            incrementWindow("PROJECT_MINUTE", MINUTE_FMT.format(reservedAt), 0, delta);
            incrementWindow("PROJECT_DAY", formatDayKey(reservedAt, properties), 0, delta);
        }
    }

    private void ensureReserveRowsPreTx(long userId, SmartSnapHybridProperties props, Instant now) {
        String pMin = MINUTE_FMT.format(now);
        String pDay = formatDayKey(now, props);
        String aMin = userId + ":" + pMin;
        String aDay = userId + ":" + pDay;
        ensureWindowRow("CONCURRENCY_GUARD", CONCURRENCY_SCOPE_KEY);
        ensureWindowRow("PROJECT_MINUTE", pMin);
        ensureWindowRow("PROJECT_DAY", pDay);
        ensureWindowRow("ACCOUNT_MINUTE", aMin);
        ensureWindowRow("ACCOUNT_DAY", aDay);
    }

    private WindowRow lockOrCreateWindowRow(String scopeType, String scopeKey) {
        WindowRow row = lockWindowRowOrNull(scopeType, scopeKey);
        if (row != null) {
            return row;
        }
        ensureWindowRow(scopeType, scopeKey);
        return lockWindowRow(scopeType, scopeKey);
    }

    private void ensureWindowRowIsolated(String scopeType, String scopeKey) {
        ensureWindowRow(scopeType, scopeKey);
    }

    private void ensureWindowRow(String scopeType, String scopeKey) {
        jdbcTemplate.update("""
                INSERT IGNORE INTO smart_snap_provider_usage_windows
                    (scope_type, scope_key, request_count, token_count, active_concurrency)
                VALUES (?, ?, 0, 0, 0)
                """, scopeType, scopeKey);
    }

    private WindowRow findWindowRow(String scopeType, String scopeKey) {
        return jdbcTemplate.query("""
                SELECT request_count, token_count, active_concurrency, cooldown_until
                FROM smart_snap_provider_usage_windows
                WHERE scope_type = ? AND scope_key = ?
                """, (rs, rowNum) -> {
            Timestamp ts = rs.getTimestamp("cooldown_until");
            return new WindowRow(
                    rs.getInt("request_count"),
                    rs.getLong("token_count"),
                    rs.getInt("active_concurrency"),
                    ts == null ? null : ts.toInstant()
            );
        }, scopeType, scopeKey).stream().findFirst().orElse(null);
    }

    private WindowRow lockWindowRowOrNull(String scopeType, String scopeKey) {
        return jdbcTemplate.query("""
                SELECT request_count, token_count, active_concurrency, cooldown_until
                FROM smart_snap_provider_usage_windows
                WHERE scope_type = ? AND scope_key = ?
                FOR UPDATE
                """, (rs, rowNum) -> {
            Timestamp ts = rs.getTimestamp("cooldown_until");
            return new WindowRow(
                    rs.getInt("request_count"),
                    rs.getLong("token_count"),
                    rs.getInt("active_concurrency"),
                    ts == null ? null : ts.toInstant()
            );
        }, scopeType, scopeKey).stream().findFirst().orElse(null);
    }

    private WindowRow lockWindowRow(String scopeType, String scopeKey) {
        WindowRow row = lockWindowRowOrNull(scopeType, scopeKey);
        if (row == null) {
            throw new IllegalStateException("Expected window row for " + scopeType + ":" + scopeKey);
        }
        return row;
    }

    private void incrementWindow(String scopeType, String scopeKey, int reqDelta, long tokenDelta) {
        jdbcTemplate.update("""
                UPDATE smart_snap_provider_usage_windows
                SET request_count = request_count + ?,
                    token_count = token_count + ?
                WHERE scope_type = ? AND scope_key = ?
                """, reqDelta, tokenDelta, scopeType, scopeKey);
    }

    private static BudgetSnapshot snapshotFromDbRows(
            WindowRow pMin,
            WindowRow pDay,
            WindowRow aMin,
            WindowRow aDay,
            WindowRow guard,
            Instant now
    ) {
        Instant cooldown = (guard.cooldownUntil != null && guard.cooldownUntil.isAfter(now)) ? guard.cooldownUntil : null;
        return new BudgetSnapshot(
                pMin.requestCount,
                pMin.tokenCount,
                pDay.requestCount,
                aMin.requestCount,
                aDay.requestCount,
                guard.activeConcurrency,
                cooldown
        );
    }

    private ReservationAttempt tryReserveInMemoryLocked(
            long userId,
            int estimatedTokens,
            SmartSnapHybridProperties props,
            Instant now
    ) {
        String pMinKey = MINUTE_FMT.format(now);
        String pDayKey = formatDayKey(now, props);
        String aMinKey = userId + ":" + pMinKey;
        String aDayKey = userId + ":" + pDayKey;

        WindowBucket pMin = memoryState.projectMinutes.computeIfAbsent(pMinKey, k -> new WindowBucket());
        WindowBucket pDay = memoryState.projectDays.computeIfAbsent(pDayKey, k -> new WindowBucket());
        WindowBucket aMin = memoryState.accountMinutes.computeIfAbsent(aMinKey, k -> new WindowBucket());
        WindowBucket aDay = memoryState.accountDays.computeIfAbsent(aDayKey, k -> new WindowBucket());

        int effectiveRpm = props.effectiveProjectRpmLimit();
        long effectiveTpm = props.effectiveProjectTpmLimit();
        int effectiveRpd = props.effectiveProjectRpdLimit();

        if (memoryState.cooldownUntilEpochMs != null && memoryState.cooldownUntilEpochMs > now.toEpochMilli()) {
            int retrySec = (int) Math.max(1L, (memoryState.cooldownUntilEpochMs - now.toEpochMilli()) / 1000L);
            return new ReservationAttempt(
                    false,
                    "PROVIDER_COOLDOWN_ACTIVE",
                    "AI provider is in cooldown after rate limit; please retry later",
                    retrySec,
                    buildMemorySnapshotLocked(userId, now)
            );
        }
        if (memoryState.activeConcurrency >= props.maxConcurrentCalls()) {
            return new ReservationAttempt(
                    false,
                    "PROVIDER_CONCURRENCY_LIMIT",
                    "Too many concurrent AI requests; please try again shortly",
                    5,
                    buildMemorySnapshotLocked(userId, now)
            );
        }
        if (pMin.requestCount + 1 > effectiveRpm) {
            return new ReservationAttempt(
                    false,
                    "PROJECT_RPM_LIMIT",
                    "Project per-minute Gemini Free Tier limit reached; falling back to local AI",
                    60,
                    buildMemorySnapshotLocked(userId, now)
            );
        }
        if (pMin.tokenCount + estimatedTokens > effectiveTpm) {
            return new ReservationAttempt(
                    false,
                    "PROJECT_TPM_LIMIT",
                    "Project per-minute token budget reached; falling back to local AI",
                    60,
                    buildMemorySnapshotLocked(userId, now)
            );
        }
        if (pDay.requestCount + 1 > effectiveRpd) {
            return new ReservationAttempt(
                    false,
                    "PROJECT_RPD_LIMIT",
                    "Project daily Gemini Free Tier quota reached (resets Midnight Pacific Time); please use Quick Scan or retry tomorrow",
                    null,
                    buildMemorySnapshotLocked(userId, now)
            );
        }
        if (aMin.requestCount + 1 > props.perAccountMinuteLimit()) {
            return new ReservationAttempt(
                    false,
                    "ACCOUNT_MINUTE_LIMIT",
                    "Too many AI requests from this account in 1 minute",
                    60,
                    buildMemorySnapshotLocked(userId, now)
            );
        }
        if (aDay.requestCount + 1 > props.perAccountDailyLimit()) {
            return new ReservationAttempt(
                    false,
                    "ACCOUNT_DAILY_LIMIT",
                    "Daily Hybrid AI request limit reached for this account",
                    null,
                    buildMemorySnapshotLocked(userId, now)
            );
        }

        memoryState.activeConcurrency += 1;
        pMin.requestCount += 1;
        pMin.tokenCount += estimatedTokens;
        pDay.requestCount += 1;
        pDay.tokenCount += estimatedTokens;
        aMin.requestCount += 1;
        aMin.tokenCount += estimatedTokens;
        aDay.requestCount += 1;
        aDay.tokenCount += estimatedTokens;

        return new ReservationAttempt(true, null, null, null, buildMemorySnapshotLocked(userId, now));
    }

    private BudgetSnapshot buildMemorySnapshotLocked(long userId, Instant now) {
        String pMinKey = MINUTE_FMT.format(now);
        String pDayKey = formatDayKey(now, properties);
        String aMinKey = userId + ":" + pMinKey;
        String aDayKey = userId + ":" + pDayKey;

        WindowBucket pMin = memoryState.projectMinutes.get(pMinKey);
        WindowBucket pDay = memoryState.projectDays.get(pDayKey);
        WindowBucket aMin = memoryState.accountMinutes.get(aMinKey);
        WindowBucket aDay = memoryState.accountDays.get(aDayKey);

        Instant cooldown = (memoryState.cooldownUntilEpochMs != null && memoryState.cooldownUntilEpochMs > now.toEpochMilli())
                ? Instant.ofEpochMilli(memoryState.cooldownUntilEpochMs)
                : null;
        return new BudgetSnapshot(
                pMin == null ? 0 : pMin.requestCount,
                pMin == null ? 0L : pMin.tokenCount,
                pDay == null ? 0 : pDay.requestCount,
                aMin == null ? 0 : aMin.requestCount,
                aDay == null ? 0 : aDay.requestCount,
                memoryState.activeConcurrency,
                cooldown
        );
    }

    private void pruneExpiredWindowsLocked(Instant now) {
        String curMin = MINUTE_FMT.format(now);
        String curDay = formatDayKey(now, properties);
        memoryState.projectMinutes.keySet().removeIf(k -> !k.equals(curMin));
        memoryState.projectDays.keySet().removeIf(k -> !k.equals(curDay));
        memoryState.accountMinutes.keySet().removeIf(k -> !k.endsWith(":" + curMin));
        memoryState.accountDays.keySet().removeIf(k -> !k.endsWith(":" + curDay));
        if (memoryState.cooldownUntilEpochMs != null && memoryState.cooldownUntilEpochMs <= now.toEpochMilli()) {
            memoryState.cooldownUntilEpochMs = null;
        }
    }

    private void ensureFileLoadedLocked() {
        if (fileLoaded || fileBackupPath == null) {
            fileLoaded = true;
            return;
        }
        fileLoaded = true;
        if (!Files.isRegularFile(fileBackupPath)) {
            return;
        }
        try {
            String json = Files.readString(fileBackupPath, StandardCharsets.UTF_8);
            if (!json.isBlank()) {
                PersistentState loaded = objectMapper.readValue(json, PersistentState.class);
                if (loaded != null) {
                    loaded.activeConcurrency = 0;
                    memoryState = loaded;
                }
            }
        } catch (Exception ignored) {
            memoryState = new PersistentState();
        }
    }

    private void persistFileLocked() {
        if (fileBackupPath == null) {
            return;
        }
        try {
            Path parent = fileBackupPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = fileBackupPath.resolveSibling(fileBackupPath.getFileName() + ".tmp");
            String payload = objectMapper.writeValueAsString(memoryState);
            Files.writeString(tmp, payload, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, fileBackupPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, fileBackupPath, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
            // Only used in FAKE_QA unit tests when DB tables are absent.
        }
    }

    private record WindowRow(int requestCount, long tokenCount, int activeConcurrency, Instant cooldownUntil) {}

    public static class WindowBucket {
        public int requestCount;
        public long tokenCount;
    }

    public static class PersistentState {
        public Map<String, WindowBucket> projectMinutes = new HashMap<>();
        public Map<String, WindowBucket> projectDays = new HashMap<>();
        public Map<String, WindowBucket> accountMinutes = new HashMap<>();
        public Map<String, WindowBucket> accountDays = new HashMap<>();
        public int activeConcurrency;
        public Long cooldownUntilEpochMs;
    }
}
