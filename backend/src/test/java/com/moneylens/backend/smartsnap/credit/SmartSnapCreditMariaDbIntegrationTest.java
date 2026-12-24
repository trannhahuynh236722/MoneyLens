package com.moneylens.backend.smartsnap.credit;

import com.moneylens.backend.MoneylensBackendApplication;
import com.moneylens.backend.qa.QaMariaDbSupport;
import com.moneylens.backend.smartsnap.credit.dto.CreditReservationResult;
import com.moneylens.backend.smartsnap.credit.dto.CreditSettlementResult;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Isolated MariaDB 10.4.32 InnoDB + DDL + Concurrency QA integration suite for SS-01 Credit Foundation.
 * Opt-in only (-Dmoneylens.mariadb.qa=true). Never touches port 3306 or moneylens_db.
 * Verifies the exact proposed migration DDL (up/down/preflight) and all 19 SS-01.1 acceptance invariants.
 */
@EnabledIfSystemProperty(named = "moneylens.mariadb.qa", matches = "true")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-qa",
        "spring.sql.init.mode=never",
        "moneylens.smartsnap.credits.enabled=true",
        "moneylens.smartsnap.credits.lease-seconds=60",
        "moneylens.smartsnap.credits.gemini-configured=false"
})
@Import(SmartSnapCreditMariaDbIntegrationTest.QaDataSourceConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SmartSnapCreditMariaDbIntegrationTest {

    static final String QA_DATABASE = "moneylens_qa_" + UUID.randomUUID().toString().replace("-", "");
    static final Path CREDIT_MIGRATIONS = Path.of("docs/migrations/smart-snap-credits");
    static final List<String> SMART_SNAP_TABLES = List.of(
            "smart_snap_entitlement_grants",
            "smart_snap_analysis_requests",
            "smart_snap_credit_ledger"
    );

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

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtEncoder jwtEncoder;

    @Autowired
    SmartSnapEntitlementInitializer initializer;

    @Autowired
    SmartSnapCreditService creditService;

    @Autowired
    SmartSnapExpiredReservationRecovery recovery;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void applyProposedDdlOnIsolatedContainer() throws Exception {
        assertTrue(DATABASE.isRunning(), "Disposable MariaDB container must be running");
        assertNotEquals(3306, DATABASE.getMappedPort(3306), "QA container must never bind port 3306");

        try (Connection conn = QaMariaDbSupport.connect(DATABASE, QA_DATABASE)) {
            assertEquals(QA_DATABASE, conn.getCatalog());
            assertNotEquals("moneylens_db", conn.getCatalog());

            // 1. Create verified MoneyLens users table shape (auth-users-contract.sql)
            new ResourceDatabasePopulator(new ClassPathResource("qa/auth-users-contract.sql")).populate(conn);

            // 2. Verify pre-migration preflight conditions before applying proposed UP DDL
            try (var st = conn.createStatement()) {
                try (var rs = st.executeQuery("SELECT VERSION(), DATABASE()")) {
                    assertTrue(rs.next());
                    assertTrue(rs.getString(1).startsWith("10.4.32-MariaDB"));
                    assertEquals(QA_DATABASE, rs.getString(2));
                }
                try (var rs = st.executeQuery("""
                        SELECT COUNT(*) FROM information_schema.TABLES
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME IN ('smart_snap_entitlement_grants','smart_snap_analysis_requests','smart_snap_credit_ledger')
                        """)) {
                    assertTrue(rs.next());
                    assertEquals(0, rs.getInt(1), "Smart Snap tables must not exist before UP migration");
                }
            }

            // 3. Execute exact DDL extracted from smart-snap-credits.up.sql.proposed
            executeCommentedSqlProposal(conn, "smart-snap-credits.up.sql.proposed");
        }
    }

    @BeforeEach
    void cleanRows() {
        jdbc.update("DELETE FROM smart_snap_credit_ledger");
        jdbc.update("DELETE FROM smart_snap_analysis_requests");
        jdbc.update("DELETE FROM smart_snap_entitlement_grants");
        jdbc.update("DELETE FROM users");
    }

    @Test
    void proposedDdlShapeAndReadOnlyPreflight_verifiedOnIsolatedMariaDb10432() {
        String version = jdbc.queryForObject("SELECT VERSION()", String.class);
        String activeDb = jdbc.queryForObject("SELECT DATABASE()", String.class);
        assertNotNull(version);
        assertTrue(version.startsWith("10.4.32-MariaDB"), "Unexpected MariaDB version: " + version);
        assertEquals(QA_DATABASE, activeDb);
        assertNotEquals("moneylens_db", activeDb);

        assertEquals(1, jdbc.queryForObject("SELECT @@foreign_key_checks", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT @@unique_checks", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT @@check_constraint_checks", Integer.class));

        for (String table : SMART_SNAP_TABLES) {
            String engine = jdbc.queryForObject("""
                    SELECT ENGINE FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?
                    """, String.class, table);
            String collation = jdbc.queryForObject("""
                    SELECT TABLE_COLLATION FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?
                    """, String.class, table);
            assertEquals("InnoDB", engine, "Expected InnoDB for " + table);
            assertEquals("utf8mb4_unicode_ci", collation, "Expected utf8mb4_unicode_ci for " + table);
        }

        String extra = jdbc.queryForObject("""
                SELECT EXTRA FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'smart_snap_credit_ledger'
                  AND COLUMN_NAME = 'settlement_slot'
                """, String.class);
        assertNotNull(extra);
        assertTrue(extra.toUpperCase().contains("STORED GENERATED"), "Expected STORED GENERATED settlement_slot, got: " + extra);
    }

    @Test
    void cases1To3_initialGrantOnce_repeatedAndConcurrentInit_andReadOnlyGetCredits() throws Exception {
        long userId = insertUser("alice@example.com", "ACTIVE");
        String token = mintJwt(userId);

        // Unauthenticated requests are rejected with 401
        var unauth = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/smart-snap/credits")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(401, unauth.statusCode());

        // Case 3: Read-only GET /credits does not create grant or ledger rows
        var getBefore = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/smart-snap/credits"))
                        .header("Authorization", "Bearer " + token)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, getBefore.statusCode());
        assertTrue(getBefore.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
        assertTrue(getBefore.body().contains("\"entitlementInitialized\":false"));
        assertTrue(getBefore.body().contains("\"eligibleForInitialGrant\":true"));
        assertTrue(getBefore.body().contains("\"remainingCredits\":0"));
        assertTrue(getBefore.body().contains("\"deepAnalysisAvailable\":false"));
        assertEquals(0, countRows("smart_snap_entitlement_grants", userId));
        assertEquals(0, countRows("smart_snap_credit_ledger", userId));

        // Cases 1 & 2: 8 concurrent initializations grant exactly 10 once
        var pool = Executors.newFixedThreadPool(8);
        var latch = new CountDownLatch(1);
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> {
                latch.await(5, TimeUnit.SECONDS);
                return initializer.initializeForUser(userId).remainingCredits();
            });
        }
        var futures = tasks.stream().map(pool::submit).toList();
        latch.countDown();
        for (var f : futures) {
            assertEquals(10, f.get(15, TimeUnit.SECONDS));
        }
        pool.shutdown();

        assertEquals(1, countRows("smart_snap_entitlement_grants", userId));
        assertEquals(1, countRows("smart_snap_credit_ledger", userId));
        assertEquals(10, ledgerSum(userId));

        // Spend 1 credit then verify repeated HTTP & service initialization never re-grants
        String fp = fingerprint(userId, 101);
        var res = creditService.reserveCredit(userId, UUID.randomUUID().toString(), fp, SmartSnapAnalysisMode.DEEP_OBJECT);
        creditService.settleSuccess(userId, res.requestId(), res.leaseToken(), "gemini-flash", "{\"item\":\"tea\"}");

        var repeatedInitHttp = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/smart-snap/entitlements/initialize"))
                        .header("Authorization", "Bearer " + token)
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, repeatedInitHttp.statusCode());
        assertTrue(repeatedInitHttp.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
        assertTrue(repeatedInitHttp.body().contains("\"lifetimeGranted\":10"));
        assertTrue(repeatedInitHttp.body().contains("\"remainingCredits\":9"));
        assertTrue(repeatedInitHttp.body().contains("\"usedCredits\":1"));
        assertEquals(1, countRows("smart_snap_entitlement_grants", userId));
        assertEquals(1, countLedgerEntriesByType(userId, "GRANT"));

        // Bounded history endpoint returns user-scoped entries with Cache-Control: no-store
        var historyHttp = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/smart-snap/credits/history?limit=2"))
                        .header("Authorization", "Bearer " + token)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, historyHttp.statusCode());
        assertTrue(historyHttp.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
        assertTrue(historyHttp.body().contains("\"limit\":2"));
        assertTrue(historyHttp.body().contains("\"hasMore\":true"));
    }

    @Test
    void case4_ineligibleAccounts_lockedAndDeleted_rejectedOnInitAndReserve() {
        long lockedUser = insertUser("locked@example.com", "LOCKED");
        long deletedUser = insertUser("deleted@example.com", "DELETED");

        var lockedSummary = creditService.getCreditSummary(lockedUser);
        assertFalse(lockedSummary.entitlementInitialized());
        assertFalse(lockedSummary.eligibleForInitialGrant());
        assertFalse(lockedSummary.deepAnalysisAvailable());

        var exLockedInit = assertThrows(SmartSnapCreditException.class, () -> initializer.initializeForUser(lockedUser));
        assertEquals(HttpStatus.FORBIDDEN, exLockedInit.status());
        assertEquals("ACCOUNT_INELIGIBLE", exLockedInit.errorCode());

        var exDeletedInit = assertThrows(SmartSnapCreditException.class, () -> initializer.initializeForUser(deletedUser));
        assertEquals(HttpStatus.FORBIDDEN, exDeletedInit.status());
        assertEquals("ACCOUNT_INELIGIBLE", exDeletedInit.errorCode());

        assertEquals(0, countRows("smart_snap_entitlement_grants", lockedUser));
        assertEquals(0, countRows("smart_snap_entitlement_grants", deletedUser));

        // Account initialized while ACTIVE, then locked later -> reserve must be rejected
        long transitionedUser = insertUser("transitioned@example.com", "ACTIVE");
        initializer.initializeForUser(transitionedUser);
        jdbc.update("UPDATE users SET account_status = 'LOCKED' WHERE user_id = ?", transitionedUser);

        var exLockedReserve = assertThrows(SmartSnapCreditException.class, () ->
                creditService.reserveCredit(transitionedUser, UUID.randomUUID().toString(),
                        fingerprint(transitionedUser, 201), SmartSnapAnalysisMode.DEEP_OBJECT));
        assertEquals(HttpStatus.FORBIDDEN, exLockedReserve.status());
        assertEquals("ACCOUNT_INELIGIBLE", exLockedReserve.errorCode());
        assertEquals(0, countRows("smart_snap_analysis_requests", transitionedUser));
        assertEquals(10, ledgerSum(transitionedUser));
    }

    @Test
    void case5_fifteenConcurrentReservationsAgainstTenCredits_neverOverspends() throws Exception {
        long userId = insertUser("bob@example.com", "ACTIVE");
        initializer.initializeForUser(userId);

        var pool = Executors.newFixedThreadPool(15);
        var latch = new CountDownLatch(1);
        var reservedCount = new AtomicInteger();
        var exhaustedCount = new AtomicInteger();
        List<Callable<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            int idx = i;
            tasks.add(() -> {
                latch.await(5, TimeUnit.SECONDS);
                String key = UUID.randomUUID().toString();
                String fp = fingerprint(userId, idx + 1);
                try {
                    var res = creditService.reserveCredit(userId, key, fp, SmartSnapAnalysisMode.DEEP_OBJECT);
                    if (res.outcome() == CreditReservationResult.Outcome.RESERVED_NEW) {
                        reservedCount.incrementAndGet();
                    }
                } catch (SmartSnapCreditException ex) {
                    if ("CREDITS_EXHAUSTED".equals(ex.errorCode())) {
                        exhaustedCount.incrementAndGet();
                    } else {
                        throw ex;
                    }
                }
                return null;
            });
        }
        var futures = tasks.stream().map(pool::submit).toList();
        latch.countDown();
        for (var f : futures) {
            f.get(20, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertEquals(10, reservedCount.get());
        assertEquals(5, exhaustedCount.get());

        var summary = creditService.getCreditSummary(userId);
        assertEquals(10, summary.lifetimeGranted());
        assertEquals(0, summary.remainingCredits());
        assertEquals(10, summary.reservedCredits());
        assertEquals(0, summary.usedCredits());

        assertEquals(1, countLedgerEntriesByType(userId, "GRANT"));
        assertEquals(10, countLedgerEntriesByType(userId, "RESERVE"));
        assertEquals(0, countLedgerEntriesByType(userId, "COMMIT"));
        assertEquals(0, countLedgerEntriesByType(userId, "RELEASE"));
        assertEquals(10, countRows("smart_snap_analysis_requests", userId));
        assertEquals(0, ledgerSum(userId));
    }

    @Test
    void cases6To8_successFailureUnknownSettlement_andDuplicateSettlementImmutability() {
        long userId = insertUser("settle@example.com", "ACTIVE");
        initializer.initializeForUser(userId);

        // Case 6: Successful settlement consumes exactly 1 credit
        var rSuccess = creditService.reserveCredit(userId, UUID.randomUUID().toString(),
                fingerprint(userId, 301), SmartSnapAnalysisMode.DEEP_OBJECT);
        assertEquals(9, rSuccess.remainingCredits());
        var s1 = creditService.settleSuccess(userId, rSuccess.requestId(), rSuccess.leaseToken(),
                "gemini-flash", "{\"label\":\"coffee\"}");
        assertTrue(s1.settledByThisCall());
        assertEquals(SmartSnapRequestStatus.SUCCEEDED, s1.authoritativeStatus());
        assertEquals(9, s1.remainingCredits());
        assertEquals(1, countLedgerForRequest(rSuccess.requestId(), "RESERVE"));
        assertEquals(1, countLedgerForRequest(rSuccess.requestId(), "COMMIT"));
        assertEquals(0, countLedgerForRequest(rSuccess.requestId(), "RELEASE"));

        // Case 8a: Duplicate settleSuccess & cross-type settleFailure on SUCCEEDED request do not alter balance
        var s1Dup = creditService.settleSuccess(userId, rSuccess.requestId(), rSuccess.leaseToken(),
                "gemini-flash", "{\"label\":\"coffee\"}");
        assertFalse(s1Dup.settledByThisCall());
        assertEquals(SmartSnapRequestStatus.SUCCEEDED, s1Dup.authoritativeStatus());
        assertEquals(9, s1Dup.remainingCredits());

        var s1FailAfterCommit = creditService.settleFailure(userId, rSuccess.requestId(), rSuccess.leaseToken(), "LATE_ERR");
        assertFalse(s1FailAfterCommit.settledByThisCall());
        assertEquals(SmartSnapRequestStatus.SUCCEEDED, s1FailAfterCommit.authoritativeStatus());
        assertEquals(9, s1FailAfterCommit.remainingCredits());
        assertEquals(0, countLedgerForRequest(rSuccess.requestId(), "RELEASE"));

        // Case 7a: Failed settlement restores exactly 1 credit
        var rFail = creditService.reserveCredit(userId, UUID.randomUUID().toString(),
                fingerprint(userId, 302), SmartSnapAnalysisMode.DEEP_RECEIPT_REDACTED);
        assertEquals(8, rFail.remainingCredits());
        var f1 = creditService.settleFailure(userId, rFail.requestId(), rFail.leaseToken(), "PROVIDER_503");
        assertTrue(f1.settledByThisCall());
        assertEquals(SmartSnapRequestStatus.FAILED, f1.authoritativeStatus());
        assertEquals("PROVIDER_503", f1.recordedFailureCode());
        assertEquals(9, f1.remainingCredits());
        assertEquals(1, countLedgerForRequest(rFail.requestId(), "RELEASE"));

        // Case 8b: Duplicate settleFailure does not alter balance again
        var f1Dup = creditService.settleFailure(userId, rFail.requestId(), rFail.leaseToken(), "PROVIDER_503");
        assertFalse(f1Dup.settledByThisCall());
        assertEquals(SmartSnapRequestStatus.FAILED, f1Dup.authoritativeStatus());
        assertEquals(9, f1Dup.remainingCredits());
        assertEquals(1, countLedgerForRequest(rFail.requestId(), "RELEASE"));

        // Case 7b: Unknown-outcome settlement restores exactly 1 credit
        var rUnknown = creditService.reserveCredit(userId, UUID.randomUUID().toString(),
                fingerprint(userId, 303), SmartSnapAnalysisMode.DEEP_AUTO);
        assertEquals(8, rUnknown.remainingCredits());
        var u1 = creditService.settleUnknownOutcome(userId, rUnknown.requestId(), rUnknown.leaseToken(), "PROVIDER_TIMEOUT");
        assertTrue(u1.settledByThisCall());
        assertEquals(SmartSnapRequestStatus.UNKNOWN_OUTCOME, u1.authoritativeStatus());
        assertEquals("PROVIDER_TIMEOUT", u1.recordedFailureCode());
        assertEquals(9, u1.remainingCredits());
        assertEquals(1, countLedgerForRequest(rUnknown.requestId(), "RELEASE"));

        // Case 8c: Duplicate settleUnknownOutcome does not alter balance again
        var u1Dup = creditService.settleUnknownOutcome(userId, rUnknown.requestId(), rUnknown.leaseToken(), "PROVIDER_TIMEOUT");
        assertFalse(u1Dup.settledByThisCall());
        assertEquals(SmartSnapRequestStatus.UNKNOWN_OUTCOME, u1Dup.authoritativeStatus());
        assertEquals(9, u1Dup.remainingCredits());
        assertEquals(1, countLedgerForRequest(rUnknown.requestId(), "RELEASE"));

        var finalSummary = creditService.getCreditSummary(userId);
        assertEquals(10, finalSummary.lifetimeGranted());
        assertEquals(9, finalSummary.remainingCredits());
        assertEquals(0, finalSummary.reservedCredits());
        assertEquals(1, finalSummary.usedCredits());
        assertEquals(9, ledgerSum(userId));
    }

    @Test
    void cases9To11_dbConstraintsRejectDualSettlementInvalidDeltasAndCrossAccountRefs() {
        long userA = insertUser("usera@example.com", "ACTIVE");
        long userB = insertUser("userb@example.com", "ACTIVE");
        initializer.initializeForUser(userA);
        initializer.initializeForUser(userB);

        Long grantA = jdbc.queryForObject(
                "SELECT grant_id FROM smart_snap_entitlement_grants WHERE user_id = ?", Long.class, userA);
        assertNotNull(grantA);

        var resCommit = creditService.reserveCredit(userA, UUID.randomUUID().toString(),
                fingerprint(userA, 401), SmartSnapAnalysisMode.DEEP_OBJECT);
        var settledCommit = creditService.settleSuccess(userA, resCommit.requestId(), resCommit.leaseToken(),
                "gemini-flash", "{\"ok\":true}");
        assertEquals(SmartSnapRequestStatus.SUCCEEDED, settledCommit.authoritativeStatus());

        var resRelease = creditService.reserveCredit(userA, UUID.randomUUID().toString(),
                fingerprint(userA, 402), SmartSnapAnalysisMode.DEEP_OBJECT);
        var settledRelease = creditService.settleFailure(userA, resRelease.requestId(), resRelease.leaseToken(), "ERR");
        assertEquals(SmartSnapRequestStatus.FAILED, settledRelease.authoritativeStatus());

        // Case 9: COMMIT + RELEASE mutually exclusive in BOTH directions (uq_ss_ledger_req_settlement -> 1062)
        assertSqlError(1062, () -> jdbc.update("""
                INSERT INTO smart_snap_credit_ledger (user_id, entry_type, delta, request_id, grant_id)
                VALUES (?, 'RELEASE', 1, ?, NULL)
                """, userA, resCommit.requestId()));
        assertSqlError(1062, () -> jdbc.update("""
                INSERT INTO smart_snap_credit_ledger (user_id, entry_type, delta, request_id, grant_id)
                VALUES (?, 'COMMIT', 0, ?, NULL)
                """, userA, resRelease.requestId()));

        // Case 10: Invalid ledger deltas & invalid reference shapes rejected by CHECK (chk_ss_ledger_delta_and_refs -> 4025)
        assertSqlError(4025, () -> jdbc.update("""
                INSERT INTO smart_snap_credit_ledger (user_id, entry_type, delta, request_id, grant_id)
                VALUES (?, 'RESERVE', -5, ?, NULL)
                """, userA, resCommit.requestId()));
        assertSqlError(4025, () -> jdbc.update("""
                INSERT INTO smart_snap_credit_ledger (user_id, entry_type, delta, request_id, grant_id)
                VALUES (?, 'GRANT', 20, NULL, ?)
                """, userA, grantA));
        assertSqlError(4025, () -> jdbc.update("""
                INSERT INTO smart_snap_credit_ledger (user_id, entry_type, delta, request_id, grant_id)
                VALUES (?, 'COMMIT', -1, ?, NULL)
                """, userA, resCommit.requestId()));
        assertSqlError(4025, () -> jdbc.update("""
                INSERT INTO smart_snap_credit_ledger (user_id, entry_type, delta, request_id, grant_id)
                VALUES (?, 'RELEASE', 2, ?, NULL)
                """, userA, resRelease.requestId()));
        assertSqlError(4025, () -> jdbc.update("""
                INSERT INTO smart_snap_credit_ledger (user_id, entry_type, delta, request_id, grant_id)
                VALUES (?, 'RESERVE', -1, ?, ?)
                """, userA, resCommit.requestId(), grantA));

        // Case 11: Cross-account references rejected by composite FKs (fk_ss_ledger_req & fk_ss_ledger_grant -> 1452)
        // Use an unsettled request (no COMMIT row yet) so uq_ss_ledger_req_type does not mask fk_ss_ledger_req.
        var resOpenA = creditService.reserveCredit(userA, UUID.randomUUID().toString(),
                fingerprint(userA, 403), SmartSnapAnalysisMode.DEEP_OBJECT);
        assertSqlError(1452, () -> jdbc.update("""
                INSERT INTO smart_snap_credit_ledger (user_id, entry_type, delta, request_id, grant_id)
                VALUES (?, 'COMMIT', 0, ?, NULL)
                """, userB, resOpenA.requestId()));

        // Use a grant without a GRANT ledger row yet so uq_ss_ledger_grant does not mask fk_ss_ledger_grant.
        long userC = insertUser("userc@example.com", "ACTIVE");
        jdbc.update("""
                INSERT INTO smart_snap_entitlement_grants (user_id, grant_type, grant_key, credits_granted)
                VALUES (?, 'LAZY_EXPLICIT_INIT', 'LIFETIME_FREE_10', 10)
                """, userC);
        Long grantC = jdbc.queryForObject(
                "SELECT grant_id FROM smart_snap_entitlement_grants WHERE user_id = ?", Long.class, userC);
        assertNotNull(grantC);
        assertSqlError(1452, () -> jdbc.update("""
                INSERT INTO smart_snap_credit_ledger (user_id, entry_type, delta, request_id, grant_id)
                VALUES (?, 'GRANT', 10, NULL, ?)
                """, userB, grantC));

        // Service-level cross-account isolation
        var crossEx = assertThrows(SmartSnapCreditException.class, () ->
                creditService.settleSuccess(userB, resOpenA.requestId(), resOpenA.leaseToken(),
                        "gemini-flash", "{\"hijack\":true}"));
        assertEquals(HttpStatus.NOT_FOUND, crossEx.status());
        assertEquals("ANALYSIS_REQUEST_NOT_FOUND", crossEx.errorCode());
    }

    @Test
    void case12_lateSuccessAfterLeaseExpiry_beforeRecoveryRuns_cannotBecomeSucceeded() {
        long userId = insertUser("late@example.com", "ACTIVE");
        initializer.initializeForUser(userId);
        var res = creditService.reserveCredit(userId, UUID.randomUUID().toString(),
                fingerprint(userId, 501), SmartSnapAnalysisMode.DEEP_OBJECT);

        // Force lease expiry strictly in MariaDB clock without running recovery yet
        jdbc.update("""
                UPDATE smart_snap_analysis_requests
                SET lease_expires_at = DATE_SUB(UTC_TIMESTAMP(), INTERVAL 5 SECOND)
                WHERE request_id = ?
                """, res.requestId());

        // Wrong lease token must be rejected with 409 INVALID_LEASE_TOKEN without mutating status
        var badTokenEx = assertThrows(SmartSnapCreditException.class, () ->
                creditService.settleSuccess(userId, res.requestId(), UUID.randomUUID().toString(),
                        "gemini-flash", "{\"spoof\":true}"));
        assertEquals(HttpStatus.CONFLICT, badTokenEx.status());
        assertEquals("INVALID_LEASE_TOKEN", badTokenEx.errorCode());

        // Late response with real lease token after expiry cannot become SUCCEEDED
        var lateResult = creditService.settleSuccess(userId, res.requestId(), res.leaseToken(),
                "gemini-flash", "{\"late\":true}");
        assertFalse(lateResult.settledByThisCall());
        assertEquals(SmartSnapRequestStatus.EXPIRED, lateResult.authoritativeStatus());
        assertEquals("LEASE_EXPIRED_LATE_RESPONSE", lateResult.recordedFailureCode());
        assertEquals(10, lateResult.remainingCredits());

        assertEquals("EXPIRED", requestStatus(res.requestId()));
        assertEquals(1, countLedgerForRequest(res.requestId(), "RELEASE"));
        assertEquals(0, countLedgerForRequest(res.requestId(), "COMMIT"));
        assertEquals(10, creditService.getCreditSummary(userId).remainingCredits());
        assertEquals(0, recovery.recoverExpiredReservations());
    }

    @Test
    void case13_concurrentSettlementAndExpirationRecovery_produceExactlyOneTerminalOutcome() throws Exception {
        long userId = insertUser("race@example.com", "ACTIVE");
        initializer.initializeForUser(userId);

        var pool = Executors.newFixedThreadPool(4);
        try {
            // Round A: 5 expired reservations racing settleSuccess vs recovery
            for (int i = 0; i < 5; i++) {
                var res = creditService.reserveCredit(userId, UUID.randomUUID().toString(),
                        fingerprint(userId, 600 + i), SmartSnapAnalysisMode.DEEP_OBJECT);
                jdbc.update("""
                        UPDATE smart_snap_analysis_requests
                        SET lease_expires_at = DATE_SUB(UTC_TIMESTAMP(), INTERVAL 5 SECOND)
                        WHERE request_id = ?
                        """, res.requestId());

                var latch = new CountDownLatch(1);
                var fSettle = pool.submit(() -> {
                    latch.await(5, TimeUnit.SECONDS);
                    return creditService.settleSuccess(userId, res.requestId(), res.leaseToken(),
                            "gemini-flash", "{\"race\":true}");
                });
                var fRecover = pool.submit(() -> {
                    latch.await(5, TimeUnit.SECONDS);
                    return recovery.recoverExpiredReservations();
                });
                latch.countDown();

                CreditSettlementResult settleOut = fSettle.get(15, TimeUnit.SECONDS);
                int recoveredCount = fRecover.get(15, TimeUnit.SECONDS);

                assertFalse(settleOut.settledByThisCall());
                assertEquals(SmartSnapRequestStatus.EXPIRED, settleOut.authoritativeStatus());
                assertTrue(recoveredCount == 0 || recoveredCount == 1);
                assertEquals("EXPIRED", requestStatus(res.requestId()));
                assertEquals(1, countLedgerForRequest(res.requestId(), "RELEASE"));
                assertEquals(0, countLedgerForRequest(res.requestId(), "COMMIT"));
                assertEquals(10, ledgerSum(userId));
            }

            // Round B: 5 expired reservations racing settleFailure vs recovery
            for (int i = 0; i < 5; i++) {
                var res = creditService.reserveCredit(userId, UUID.randomUUID().toString(),
                        fingerprint(userId, 700 + i), SmartSnapAnalysisMode.DEEP_OBJECT);
                jdbc.update("""
                        UPDATE smart_snap_analysis_requests
                        SET lease_expires_at = DATE_SUB(UTC_TIMESTAMP(), INTERVAL 5 SECOND)
                        WHERE request_id = ?
                        """, res.requestId());

                var latch = new CountDownLatch(1);
                var fFail = pool.submit(() -> {
                    latch.await(5, TimeUnit.SECONDS);
                    return creditService.settleFailure(userId, res.requestId(), res.leaseToken(), "UPSTREAM_ERR");
                });
                var fRecover = pool.submit(() -> {
                    latch.await(5, TimeUnit.SECONDS);
                    return recovery.recoverExpiredReservations();
                });
                latch.countDown();

                CreditSettlementResult failOut = fFail.get(15, TimeUnit.SECONDS);
                int recoveredCount = fRecover.get(15, TimeUnit.SECONDS);

                // Exactly one winner between settleFailure and recovery
                assertEquals(1, (failOut.settledByThisCall() ? 1 : 0) + recoveredCount);
                assertTrue(Set.of("FAILED", "EXPIRED").contains(requestStatus(res.requestId())));
                assertEquals(1, countLedgerForRequest(res.requestId(), "RELEASE"));
                assertEquals(0, countLedgerForRequest(res.requestId(), "COMMIT"));
                assertEquals(10, ledgerSum(userId));
            }

            // Round C: Active non-expired reservation racing settleSuccess vs settleFailure
            var activeRes = creditService.reserveCredit(userId, UUID.randomUUID().toString(),
                    fingerprint(userId, 799), SmartSnapAnalysisMode.DEEP_OBJECT);
            var latch = new CountDownLatch(1);
            var fWinSuccess = pool.submit(() -> {
                latch.await(5, TimeUnit.SECONDS);
                return creditService.settleSuccess(userId, activeRes.requestId(), activeRes.leaseToken(),
                        "gemini-flash", "{\"ok\":1}");
            });
            var fWinFail = pool.submit(() -> {
                latch.await(5, TimeUnit.SECONDS);
                return creditService.settleFailure(userId, activeRes.requestId(), activeRes.leaseToken(), "RACE_ERR");
            });
            latch.countDown();

            var outSuccess = fWinSuccess.get(15, TimeUnit.SECONDS);
            var outFail = fWinFail.get(15, TimeUnit.SECONDS);
            assertEquals(1, (outSuccess.settledByThisCall() ? 1 : 0) + (outFail.settledByThisCall() ? 1 : 0));
            assertEquals(outSuccess.authoritativeStatus(), outFail.authoritativeStatus());
            int commits = countLedgerForRequest(activeRes.requestId(), "COMMIT");
            int releases = countLedgerForRequest(activeRes.requestId(), "RELEASE");
            assertEquals(1, commits + releases, "Exactly one terminal ledger settlement must exist");
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void cases14To17_persistentReplayAfterRestart_mismatch_terminalImmutability_andPurgedResult() {
        long userId = insertUser("idem@example.com", "ACTIVE");
        initializer.initializeForUser(userId);

        String keySuccess = UUID.randomUUID().toString();
        String fpSuccess = fingerprint(userId, 801);
        String fpDifferent = fingerprint(userId, 802);

        // 1. Reserve & settle SUCCEEDED
        var r1 = creditService.reserveCredit(userId, keySuccess, fpSuccess, SmartSnapAnalysisMode.DEEP_OBJECT);
        creditService.settleSuccess(userId, r1.requestId(), r1.leaseToken(), "gemini-flash", "{\"total\":45000}");

        // 2. Reserve & settle FAILED
        String keyFail = UUID.randomUUID().toString();
        String fpFail = fingerprint(userId, 803);
        var r2 = creditService.reserveCredit(userId, keyFail, fpFail, SmartSnapAnalysisMode.DEEP_OBJECT);
        creditService.settleFailure(userId, r2.requestId(), r2.leaseToken(), "QUOTA_429");

        // 3. Reserve & expire (EXPIRED)
        String keyExpired = UUID.randomUUID().toString();
        String fpExpired = fingerprint(userId, 804);
        var r3 = creditService.reserveCredit(userId, keyExpired, fpExpired, SmartSnapAnalysisMode.DEEP_OBJECT);
        jdbc.update("""
                UPDATE smart_snap_analysis_requests
                SET lease_expires_at = DATE_SUB(UTC_TIMESTAMP(), INTERVAL 5 SECOND)
                WHERE request_id = ?
                """, r3.requestId());
        assertEquals(1, recovery.recoverExpiredReservations());

        // 4. Reserve & settle UNKNOWN_OUTCOME
        String keyUnknown = UUID.randomUUID().toString();
        String fpUnknown = fingerprint(userId, 805);
        var r4 = creditService.reserveCredit(userId, keyUnknown, fpUnknown, SmartSnapAnalysisMode.DEEP_OBJECT);
        creditService.settleUnknownOutcome(userId, r4.requestId(), r4.leaseToken(), "SOCKET_RESET");

        int ledgerBeforeRestart = countRows("smart_snap_credit_ledger", userId);
        int reqsBeforeRestart = countRows("smart_snap_analysis_requests", userId);
        assertEquals(9, ledgerSum(userId));

        // Simulate service restart: brand-new service & repository instances with zero shared in-memory state
        var freshProps = new SmartSnapCreditProperties(true, 60, 50, 50, 100, false);
        var restartedService = new SmartSnapCreditService(new SmartSnapCreditRepository(jdbc), freshProps);
        var tx = new TransactionTemplate(transactionManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        // Case 14: Persistent replay after restart
        var replayedSuccess = tx.execute(s ->
                restartedService.reserveCredit(userId, keySuccess, fpSuccess, SmartSnapAnalysisMode.DEEP_OBJECT));
        assertNotNull(replayedSuccess);
        assertEquals(CreditReservationResult.Outcome.REPLAYED_SUCCESS, replayedSuccess.outcome());
        assertEquals(r1.requestId(), replayedSuccess.requestId());
        assertEquals("{\"total\":45000}", replayedSuccess.replayedResultJson());
        assertEquals(9, replayedSuccess.remainingCredits());

        var replayedFail = tx.execute(s ->
                restartedService.reserveCredit(userId, keyFail, fpFail, SmartSnapAnalysisMode.DEEP_OBJECT));
        assertNotNull(replayedFail);
        assertEquals(CreditReservationResult.Outcome.REPLAYED_FAILURE, replayedFail.outcome());
        assertEquals(SmartSnapRequestStatus.FAILED, replayedFail.status());
        assertEquals("QUOTA_429", replayedFail.recordedFailureCode());

        // Case 15: Same key with different fingerprint is rejected with 409 IDEMPOTENCY_PAYLOAD_MISMATCH
        var mismatchEx = assertThrows(SmartSnapCreditException.class, () ->
                tx.execute(s -> restartedService.reserveCredit(userId, keySuccess, fpDifferent, SmartSnapAnalysisMode.DEEP_OBJECT)));
        assertEquals(HttpStatus.CONFLICT, mismatchEx.status());
        assertEquals("IDEMPOTENCY_PAYLOAD_MISMATCH", mismatchEx.errorCode());

        // Case 16: Terminal requests (SUCCEEDED, FAILED, EXPIRED, UNKNOWN_OUTCOME) cannot be reopened
        var replayedExpired = tx.execute(s ->
                restartedService.reserveCredit(userId, keyExpired, fpExpired, SmartSnapAnalysisMode.DEEP_OBJECT));
        assertNotNull(replayedExpired);
        assertEquals(CreditReservationResult.Outcome.REPLAYED_FAILURE, replayedExpired.outcome());
        assertEquals(SmartSnapRequestStatus.EXPIRED, replayedExpired.status());

        var replayedUnknown = tx.execute(s ->
                restartedService.reserveCredit(userId, keyUnknown, fpUnknown, SmartSnapAnalysisMode.DEEP_OBJECT));
        assertNotNull(replayedUnknown);
        assertEquals(CreditReservationResult.Outcome.REPLAYED_FAILURE, replayedUnknown.outcome());
        assertEquals(SmartSnapRequestStatus.UNKNOWN_OUTCOME, replayedUnknown.status());

        assertEquals("SUCCEEDED", requestStatus(r1.requestId()));
        assertEquals("FAILED", requestStatus(r2.requestId()));
        assertEquals("EXPIRED", requestStatus(r3.requestId()));
        assertEquals("UNKNOWN_OUTCOME", requestStatus(r4.requestId()));
        assertEquals(ledgerBeforeRestart, countRows("smart_snap_credit_ledger", userId));
        assertEquals(reqsBeforeRestart, countRows("smart_snap_analysis_requests", userId));
        assertEquals(9, ledgerSum(userId));

        // Case 17: Purged successful result returns 410 RESULT_EXPIRED and does not allocate a new credit
        assertTrue(creditService.purgeResultPayload(userId, r1.requestId()));
        assertFalse(creditService.purgeResultPayload(userId, r1.requestId())); // idempotent purge
        assertNull(jdbc.queryForObject(
                "SELECT result_json FROM smart_snap_analysis_requests WHERE request_id = ?",
                String.class, r1.requestId()));

        var purgedEx = assertThrows(SmartSnapCreditException.class, () ->
                tx.execute(s -> restartedService.reserveCredit(userId, keySuccess, fpSuccess, SmartSnapAnalysisMode.DEEP_OBJECT)));
        assertEquals(HttpStatus.GONE, purgedEx.status());
        assertEquals("RESULT_EXPIRED", purgedEx.errorCode());
        assertEquals(ledgerBeforeRestart, countRows("smart_snap_credit_ledger", userId));
        assertEquals(reqsBeforeRestart, countRows("smart_snap_analysis_requests", userId));
        assertEquals(9, ledgerSum(userId));
    }

    @Test
    void case18_accountDeletionAndPrivacyPurge_leavesNoOrphanedCreditData() {
        long userA = insertUser("purge-a@example.com", "ACTIVE");
        long userB = insertUser("purge-b@example.com", "ACTIVE");
        initializer.initializeForUser(userA);
        initializer.initializeForUser(userB);

        // Create SUCCEEDED, FAILED, and RESERVED rows for userA
        var aSuccess = creditService.reserveCredit(userA, UUID.randomUUID().toString(),
                fingerprint(userA, 901), SmartSnapAnalysisMode.DEEP_OBJECT);
        creditService.settleSuccess(userA, aSuccess.requestId(), aSuccess.leaseToken(), "gemini-flash", "{\"ok\":1}");

        var aFail = creditService.reserveCredit(userA, UUID.randomUUID().toString(),
                fingerprint(userA, 902), SmartSnapAnalysisMode.DEEP_OBJECT);
        creditService.settleFailure(userA, aFail.requestId(), aFail.leaseToken(), "ERR");

        creditService.reserveCredit(userA, UUID.randomUUID().toString(),
                fingerprint(userA, 903), SmartSnapAnalysisMode.DEEP_AUTO);

        // Create SUCCEEDED row for userB to confirm strict isolation
        var bSuccess = creditService.reserveCredit(userB, UUID.randomUUID().toString(),
                fingerprint(userB, 904), SmartSnapAnalysisMode.DEEP_OBJECT);
        creditService.settleSuccess(userB, bSuccess.requestId(), bSuccess.leaseToken(), "gemini-flash", "{\"ok\":2}");

        assertTrue(countRows("smart_snap_credit_ledger", userA) >= 6);
        assertEquals(3, countRows("smart_snap_analysis_requests", userA));
        assertEquals(1, countRows("smart_snap_entitlement_grants", userA));

        // Account deletion cascades cleanly without FK-1451 errors or orphaned credit rows
        assertEquals(1, jdbc.update("DELETE FROM users WHERE user_id = ?", userA));
        assertEquals(0, countRows("smart_snap_credit_ledger", userA));
        assertEquals(0, countRows("smart_snap_analysis_requests", userA));
        assertEquals(0, countRows("smart_snap_entitlement_grants", userA));

        // User B remains completely untouched
        assertEquals(1, countRows("smart_snap_entitlement_grants", userB));
        assertEquals(1, countRows("smart_snap_analysis_requests", userB));
        assertEquals(9, creditService.getCreditSummary(userB).remainingCredits());
    }

    @Test
    void case19_featureDisabledWithSmartSnapSchemaAbsent_preservesExistingAppBehavior() throws Exception {
        long existingUserId = insertUser("existing-before-down@example.com", "ACTIVE");

        // Drop the 3 Smart Snap tables using exact smart-snap-credits.down.sql.proposed
        try (Connection conn = QaMariaDbSupport.connect(DATABASE, QA_DATABASE)) {
            executeCommentedSqlProposal(conn, "smart-snap-credits.down.sql.proposed");
        }

        try {
            Integer remainingSmartSnapTables = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME IN ('smart_snap_entitlement_grants','smart_snap_analysis_requests','smart_snap_credit_ledger')
                    """, Integer.class);
            assertEquals(0, remainingSmartSnapTables, "DOWN migration must drop all 3 Smart Snap tables");

            // Existing users table and rows must remain completely intact
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE user_id = ?", Integer.class, existingUserId));

            // Boot full Spring Boot app with moneylens.smartsnap.credits.enabled=false while Smart Snap schema is ABSENT
            var childCtx = new SpringApplicationBuilder(MoneylensBackendApplication.class, QaDataSourceConfiguration.class)
                    .web(WebApplicationType.SERVLET)
                    .run(
                            "--server.port=0",
                            "--spring.main.allow-bean-definition-overriding=true",
                            "--spring.sql.init.mode=never",
                            "--moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                            "--moneylens.jwt.issuer=moneylens-qa",
                            "--moneylens.smartsnap.credits.enabled=false",
                            "--moneylens.smartsnap.credits.gemini-configured=false"
                    );
            try {
                int childPort = ((WebServerApplicationContext) childCtx).getWebServer().getPort();
                assertFalse(childCtx.getBean(SmartSnapCreditProperties.class).enabled());
                var childJdbc = childCtx.getBean(JdbcTemplate.class);
                assertEquals(QA_DATABASE, childJdbc.queryForObject("SELECT DATABASE()", String.class));

                // Existing Auth registration endpoint works normally without Smart Snap tables
                var registerResp = http.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + childPort + "/api/auth/register"))
                                .header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString("""
                                        {"fullName":"Existing Flow","email":"disabled-flow@example.com","password":"ValidPassword123!"}
                                        """))
                                .build(),
                        HttpResponse.BodyHandlers.ofString()
                );
                assertTrue(registerResp.statusCode() == 200 || registerResp.statusCode() == 201,
                        "Expected existing /api/auth/register to succeed, got " + registerResp.statusCode() + ": " + registerResp.body());

                // Smart Snap endpoints fail closed with 503 SMART_SNAP_DISABLED without querying absent tables
                String token = mintJwtWith(childCtx.getBean(JwtEncoder.class), existingUserId);
                var creditsResp = http.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + childPort + "/api/v1/smart-snap/credits"))
                                .header("Authorization", "Bearer " + token)
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString()
                );
                assertEquals(503, creditsResp.statusCode());
                assertTrue(creditsResp.body().contains("\"errorCode\":\"SMART_SNAP_DISABLED\""));

                var initResp = http.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + childPort + "/api/v1/smart-snap/entitlements/initialize"))
                                .header("Authorization", "Bearer " + token)
                                .POST(HttpRequest.BodyPublishers.noBody())
                                .build(),
                        HttpResponse.BodyHandlers.ofString()
                );
                assertEquals(503, initResp.statusCode());
                assertTrue(initResp.body().contains("\"errorCode\":\"SMART_SNAP_DISABLED\""));

                var historyResp = http.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + childPort + "/api/v1/smart-snap/credits/history"))
                                .header("Authorization", "Bearer " + token)
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString()
                );
                assertEquals(503, historyResp.statusCode());
                assertTrue(historyResp.body().contains("\"errorCode\":\"SMART_SNAP_DISABLED\""));

                // Recovery worker is a safe no-op when disabled and schema absent
                var childRecovery = childCtx.getBean(SmartSnapExpiredReservationRecovery.class);
                assertEquals(0, childRecovery.recoverExpiredReservations());
            } finally {
                childCtx.close();
            }
        } finally {
            // Restore proposed UP DDL so any subsequent test sees the full SS-01 schema
            try (Connection conn = QaMariaDbSupport.connect(DATABASE, QA_DATABASE)) {
                executeCommentedSqlProposal(conn, "smart-snap-credits.up.sql.proposed");
            }
        }
    }

    private static void executeCommentedSqlProposal(Connection conn, String fileName) throws Exception {
        String proposal = Files.readString(CREDIT_MIGRATIONS.resolve(fileName));
        int start = proposal.indexOf("/*");
        int end = proposal.lastIndexOf("*/");
        assertTrue(start >= 0 && end > start, "Proposed SQL must contain commented DDL block: " + fileName);
        String ddl = proposal.substring(start + 2, end);
        try (var st = conn.createStatement()) {
            for (String statement : ddl.split(";")) {
                String trimmed = statement.trim();
                if (!trimmed.isEmpty()) {
                    st.execute(trimmed);
                }
            }
        }
    }

    private static String fingerprint(long userId, int seed) {
        return SmartSnapRequestFingerprint.compute(
                userId,
                SmartSnapAnalysisMode.DEEP_OBJECT,
                String.format("%064x", seed),
                null,
                null
        );
    }

    private static void assertSqlError(int expectedVendorCode, Runnable operation) {
        var error = assertThrows(DataAccessException.class, operation::run);
        assertInstanceOf(SQLException.class, error.getMostSpecificCause());
        assertEquals(expectedVendorCode, ((SQLException) error.getMostSpecificCause()).getErrorCode(),
                "Expected MariaDB SQL error " + expectedVendorCode + " but got: " + error.getMostSpecificCause().getMessage());
    }

    private long insertUser(String email, String status) {
        jdbc.update("INSERT INTO users (full_name, email, auth_provider, account_status) VALUES ('Test', ?, 'LOCAL', ?)",
                email, status);
        Long id = jdbc.queryForObject("SELECT user_id FROM users WHERE email = ?", Long.class, email);
        assertNotNull(id);
        return id;
    }

    private int countRows(String table, long userId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE user_id = ?", Integer.class, userId);
        return count != null ? count : 0;
    }

    private int countLedgerEntriesByType(long userId, String entryType) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM smart_snap_credit_ledger WHERE user_id = ? AND entry_type = ?",
                Integer.class, userId, entryType);
        return count != null ? count : 0;
    }

    private int countLedgerForRequest(long requestId, String entryType) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM smart_snap_credit_ledger WHERE request_id = ? AND entry_type = ?",
                Integer.class, requestId, entryType);
        return count != null ? count : 0;
    }

    private int ledgerSum(long userId) {
        Integer sum = jdbc.queryForObject(
                "SELECT COALESCE(SUM(delta), 0) FROM smart_snap_credit_ledger WHERE user_id = ?",
                Integer.class, userId);
        return sum != null ? sum : 0;
    }

    private String requestStatus(long requestId) {
        return jdbc.queryForObject(
                "SELECT status FROM smart_snap_analysis_requests WHERE request_id = ?",
                String.class, requestId);
    }

    private String mintJwt(long userId) {
        return mintJwtWith(jwtEncoder, userId);
    }

    private String mintJwtWith(JwtEncoder encoder, long userId) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder()
                .issuer("moneylens-qa")
                .subject(Long.toString(userId))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .build();
        var headers = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(headers, claims)).getTokenValue();
    }
}
