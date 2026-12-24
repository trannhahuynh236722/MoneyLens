package com.moneylens.backend.smartsnap.hybrid;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProviderBudgetGuardTest {

    private Path newTempFile(String name) throws Exception {
        Path dir = Path.of("target", "test-tmp", UUID.randomUUID().toString());
        Files.createDirectories(dir);
        return dir.resolve(name);
    }

    private SmartSnapHybridProperties props(
            SmartSnapHybridProperties.ProviderMode mode,
            Path budgetFile,
            int rpm,
            int rpd,
            int maxConc,
            int accMin,
            int accDay,
            boolean killSwitch
    ) {
        return new SmartSnapHybridProperties(
                true,
                mode,
                killSwitch,
                "gemini-3.5-flash-lite",
                mode == SmartSnapHybridProperties.ProviderMode.GEMINI ? "AIzaDummyTestKeyValueForUnitTestOnly" : "",
                "https://generativelanguage.googleapis.com",
                5000,
                15000,
                1048576,
                1024,
                1200,
                rpm,
                200_000L,
                rpd,
                maxConc,
                accMin,
                accDay,
                60,
                false,
                budgetFile == null ? "" : budgetFile.toString(),
                "minimal",
                "America/Los_Angeles",
                "2026-12-v1",
                true,
                true,
                true,
                false
        );
    }

    private JdbcTemplate noHybridTableJdbc() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), any(Class.class))).thenReturn(0);
        return jdbc;
    }

    @Test
    void enforcesRpmPerAccountAndPersistsUsageAcrossSimulatedRestartInFakeQa() throws Exception {
        Path storeFile = newTempFile("provider-budget.json");
        var now = new AtomicReference<>(Instant.parse("2026-12-06T10:00:00Z"));
        Clock fixedClock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };

        var properties = props(SmartSnapHybridProperties.ProviderMode.FAKE_QA, storeFile, 3, 5, 2, 2, 4, false);
        var store1 = new AdaptiveProviderBudgetStore(noHybridTableJdbc(), new ObjectMapper(), properties);
        var guard1 = new ProviderBudgetGuard(store1, properties, fixedClock);

        var p1 = guard1.reserveForDispatch(101L, 12_000);
        guard1.finishDispatch(p1, 900, false);

        var p2 = guard1.reserveForDispatch(101L, 12_000);
        guard1.finishDispatch(p2, 900, false);

        var accLimit = assertThrows(SmartSnapHybridException.class, () -> guard1.reserveForDispatch(101L, 12_000));
        assertEquals("ACCOUNT_MINUTE_LIMIT", accLimit.errorCode());

        var p3 = guard1.reserveForDispatch(102L, 12_000);
        guard1.finishDispatch(p3, 900, false);

        var storeAfterRestart = new AdaptiveProviderBudgetStore(noHybridTableJdbc(), new ObjectMapper(), properties);
        var guardAfterRestart = new ProviderBudgetGuard(storeAfterRestart, properties, fixedClock);

        var rpmLimit = assertThrows(SmartSnapHybridException.class, () -> guardAfterRestart.reserveForDispatch(103L, 12_000));
        assertEquals("PROJECT_RPM_LIMIT", rpmLimit.errorCode());

        now.set(now.get().plusSeconds(65));
        assertEquals(3, guardAfterRestart.currentSnapshot(103L).projectDayCount());

        var p4 = guardAfterRestart.reserveForDispatch(103L, 12_000);
        guardAfterRestart.finishDispatch(p4, null, true);

        var cooldownEx = assertThrows(SmartSnapHybridException.class, () -> guardAfterRestart.reserveForDispatch(104L, 12_000));
        assertEquals("PROVIDER_COOLDOWN_ACTIVE", cooldownEx.errorCode());
        assertNotNull(cooldownEx.retryAfterSeconds());
    }

    @Test
    void realGeminiModeFailsClosedWhenDbTablesAbsentNeverFallsBackToFileOrMemory() throws Exception {
        Path storeFile = newTempFile("should-never-be-used.json");
        var properties = props(SmartSnapHybridProperties.ProviderMode.GEMINI, storeFile, 10, 100, 2, 3, 20, false);
        var store = new AdaptiveProviderBudgetStore(noHybridTableJdbc(), new ObjectMapper(), properties);
        var guard = new ProviderBudgetGuard(store, properties, Clock.systemUTC());

        var ex = assertThrows(SmartSnapHybridException.class, () -> guard.reserveForDispatch(101L, 8_000));
        assertEquals("HYBRID_DB_PERSISTENCE_UNAVAILABLE", ex.errorCode());
        assertFalse(Files.exists(storeFile));

        var consentEx = assertThrows(SmartSnapHybridException.class, () ->
                guard.recordConsentAudit(101L, 1L, "req-1", "a".repeat(64), "2026-12-v1", true, true, true));
        assertEquals("HYBRID_DB_PERSISTENCE_UNAVAILABLE", consentEx.errorCode());
    }

    @Test
    void dailyRpdWindowUsesPacificTimeAndTokenBudgetDecoupledFromJpegBytes() throws Exception {
        Path storeFile = newTempFile("pacific-rpd.json");
        // 2026-12-07T07:59:59Z == 2026-12-06 23:59:59 PST (before midnight Pacific Time)
        var now = new AtomicReference<>(Instant.parse("2026-12-07T07:59:59Z"));
        Clock fixedClock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };

        var properties = props(SmartSnapHybridProperties.ProviderMode.FAKE_QA, storeFile, 10, 1, 2, 10, 10, false);
        var store = new AdaptiveProviderBudgetStore(noHybridTableJdbc(), new ObjectMapper(), properties);
        var guard = new ProviderBudgetGuard(store, properties, fixedClock);

        // Decoupled from JPEG byte size
        assertEquals(properties.estimatedTokensPerImage() + properties.maxOutputTokens(), guard.estimateRequestTokens());

        var p1 = guard.reserveForDispatch(101L, 10_000);
        guard.finishDispatch(p1, 900, false);
        var rpdExhausted = assertThrows(SmartSnapHybridException.class, () -> guard.reserveForDispatch(102L, 10_000));
        assertEquals("PROJECT_RPD_LIMIT", rpdExhausted.errorCode());

        // Advance 2 seconds -> 2026-12-07T08:00:01Z == 2026-12-07 00:00:01 PST -> RPD resets!
        now.set(Instant.parse("2026-12-07T08:00:01Z"));
        var p2 = guard.reserveForDispatch(102L, 10_000);
        guard.finishDispatch(p2, 900, false);
        assertEquals(1, guard.currentSnapshot(102L).projectDayCount());
    }

    @Test
    void enforcesGlobalConcurrencyKillSwitchAndModelReadinessGates() throws Exception {
        Path storeFile = newTempFile("concurrency-budget.json");
        var properties = props(SmartSnapHybridProperties.ProviderMode.FAKE_QA, storeFile, 10, 50, 1, 10, 50, false);
        var store = new AdaptiveProviderBudgetStore(noHybridTableJdbc(), new ObjectMapper(), properties);
        var guard = new ProviderBudgetGuard(store, properties, Clock.systemUTC());

        var permit = guard.reserveForDispatch(201L, 8_000);
        var concEx = assertThrows(SmartSnapHybridException.class, () -> guard.reserveForDispatch(202L, 8_000));
        assertEquals("PROVIDER_CONCURRENCY_LIMIT", concEx.errorCode());

        guard.finishDispatch(permit, 700, false);
        var permit2 = guard.reserveForDispatch(202L, 8_000);
        guard.finishDispatch(permit2, 700, false);

        var killProps = props(SmartSnapHybridProperties.ProviderMode.FAKE_QA, storeFile, 10, 50, 1, 10, 50, true);
        var killedGuard = new ProviderBudgetGuard(store, killProps, Clock.systemUTC());
        var killEx = assertThrows(SmartSnapHybridException.class, () -> killedGuard.reserveForDispatch(203L, 8_000));
        assertEquals("HYBRID_KILL_SWITCH_ACTIVE", killEx.errorCode());

        // Model readiness checks: gemini-3.8-flash rejects rpd > 20 or thinkingLevel = minimal
        var bad38Rpd = new SmartSnapHybridProperties(
                true, SmartSnapHybridProperties.ProviderMode.GEMINI, false,
                "gemini-3.8-flash", "real-looking-key-placeholder", "https://generativelanguage.googleapis.com",
                5000, 15000, 1048576, 1024, 1200,
                5, 200_000L, 25, 2, 3, 20, 60, false, "",
                "low", "America/Los_Angeles", "2026-12-v1", true, true, true, false
        );
        assertFalse(bad38Rpd.isRealProviderConfigured());

        var bad38Thinking = new SmartSnapHybridProperties(
                true, SmartSnapHybridProperties.ProviderMode.GEMINI, false,
                "gemini-3.8-flash", "real-looking-key-placeholder", "https://generativelanguage.googleapis.com",
                5000, 15000, 1048576, 1024, 1200,
                5, 200_000L, 20, 2, 3, 20, 60, false, "",
                "minimal", "America/Los_Angeles", "2026-12-v1", true, true, true, false
        );
        assertFalse(bad38Thinking.isRealProviderConfigured());
    }
}
