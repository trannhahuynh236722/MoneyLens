package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.credit.SmartSnapAnalysisMode;
import com.moneylens.backend.smartsnap.credit.SmartSnapCreditService;
import com.moneylens.backend.smartsnap.credit.SmartSnapRequestFingerprint;
import com.moneylens.backend.smartsnap.credit.SmartSnapRequestStatus;
import com.moneylens.backend.smartsnap.credit.dto.CreditReservationResult;
import com.moneylens.backend.smartsnap.credit.dto.CreditSettlementResult;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HybridAnalysisOrchestratorTest {

    private static Path newTempBudgetFile() {
        try {
            Path dir = Path.of("target", "test-tmp", UUID.randomUUID().toString());
            Files.createDirectories(dir);
            return dir.resolve("orch-budget.json");
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String validJpegB64() {
        try {
            return CloudPrivacySanitizerTest.createValidJpegBase64(24, 24);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static final String VALID_JPEG_B64 = validJpegB64();
    private static final String VALID_JPEG_SHA = SmartSnapRequestFingerprint.sha256Hex(Base64.getDecoder().decode(VALID_JPEG_B64));

    private static HybridAnalyzeRequest.CloudConsentAttestation validConsent() {
        return new HybridAnalyzeRequest.CloudConsentAttestation(
                true, true, true, true, true, false,
                "2026-12-v1",
                VALID_JPEG_SHA
        );
    }

    private SmartSnapHybridProperties enabledFakeProps(int rpmLimit) {
        return new SmartSnapHybridProperties(
                true,
                SmartSnapHybridProperties.ProviderMode.FAKE_QA,
                false,
                "gemini-3.5-flash-lite",
                "",
                "https://generativelanguage.googleapis.com",
                5000,
                15000,
                1048576,
                1024,
                1200,
                rpmLimit,
                200_000L,
                100,
                3,
                5,
                20,
                60,
                false,
                newTempBudgetFile().toString()
        );
    }

    private ProviderBudgetGuard createGuard(SmartSnapHybridProperties props) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), any(Class.class))).thenReturn(0);
        var store = new AdaptiveProviderBudgetStore(jdbc, new ObjectMapper(), props);
        return new ProviderBudgetGuard(store, props, Clock.systemUTC());
    }

    @Test
    void blocksWhenFeatureDisabledOrConsentInvalidOrCropHashMismatchWithoutTouchingCredits() {
        var creditService = mock(SmartSnapCreditService.class);
        var mapper = new ObjectMapper();
        var disabledProps = new SmartSnapHybridProperties(
                false, SmartSnapHybridProperties.ProviderMode.DISABLED, false,
                "gemini-3.5-flash-lite", "", "https://generativelanguage.googleapis.com",
                5000, 15000, 1048576, 1024, 1200, 10, 200_000L, 200, 3, 3, 20, 60, false, ""
        );
        var orchestrator = new HybridAnalysisOrchestrator(
                disabledProps, creditService, new ProcessingConsentService(), new CloudPrivacySanitizer(),
                createGuard(disabledProps), new DisabledDeepAnalysisProvider("gemini-3.5-flash-lite"),
                new StructuredResponseValidator(mapper), mapper
        );

        String key = UUID.randomUUID().toString();
        var req = new HybridAnalyzeRequest(
                SmartSnapAnalysisMode.DEEP_OBJECT, VALID_JPEG_B64, "Vinamilk", null, validConsent(), UUID.randomUUID().toString()
        );
        var ex = assertThrows(SmartSnapHybridException.class, () -> orchestrator.analyze(101L, List.of(key), req));
        assertEquals("HYBRID_ANALYSIS_DISABLED", ex.errorCode());
        verifyNoInteractions(creditService);

        var enabledProps = enabledFakeProps(10);
        var enabledOrch = new HybridAnalysisOrchestrator(
                enabledProps, creditService, new ProcessingConsentService(), new CloudPrivacySanitizer(),
                createGuard(enabledProps), new FakeGeminiProvider("gemini-3.5-flash-lite"),
                new StructuredResponseValidator(mapper), mapper
        );
        var badConsentReq = new HybridAnalyzeRequest(
                SmartSnapAnalysisMode.DEEP_OBJECT, VALID_JPEG_B64, "Vinamilk", null,
                new HybridAnalyzeRequest.CloudConsentAttestation(true, false, true, true, true, false, "2026-12-v1", VALID_JPEG_SHA)
        );
        var ageEx = assertThrows(SmartSnapHybridException.class, () -> enabledOrch.analyze(101L, List.of(key), badConsentReq));
        assertEquals("AGE_18_REQUIRED", ageEx.errorCode());

        // Crop SHA-256 mismatch -> rejected fail-closed
        var cropMismatchReq = new HybridAnalyzeRequest(
                SmartSnapAnalysisMode.DEEP_OBJECT, VALID_JPEG_B64, "Vinamilk", null,
                new HybridAnalyzeRequest.CloudConsentAttestation(true, true, true, true, true, false, "2026-12-v1", "b".repeat(64))
        );
        var mismatchEx = assertThrows(SmartSnapHybridException.class, () -> enabledOrch.analyze(101L, List.of(key), cropMismatchReq));
        assertEquals("CROP_CONSENT_MISMATCH", mismatchEx.errorCode());

        // Outdated privacy notice version -> rejected fail-closed
        var oldNoticeReq = new HybridAnalyzeRequest(
                SmartSnapAnalysisMode.DEEP_OBJECT, VALID_JPEG_B64, "Vinamilk", null,
                new HybridAnalyzeRequest.CloudConsentAttestation(true, true, true, true, true, false, "2025-01-old", VALID_JPEG_SHA)
        );
        var versionEx = assertThrows(SmartSnapHybridException.class, () -> enabledOrch.analyze(101L, List.of(key), oldNoticeReq));
        assertEquals("PRIVACY_NOTICE_VERSION_MISMATCH", versionEx.errorCode());

        verifyNoInteractions(creditService);
    }

    @Test
    void executesFullSuccessFlowAndReplaysWithoutSecondProviderCall() {
        var props = enabledFakeProps(10);
        var mapper = new ObjectMapper();
        var creditService = mock(SmartSnapCreditService.class);
        var providerCalls = new AtomicInteger(0);
        DeepAnalysisProvider spyProvider = new FakeGeminiProvider("gemini-3.5-flash-lite") {
            @Override
            public ProviderResult analyze(ProviderRequest request) {
                providerCalls.incrementAndGet();
                return super.analyze(request);
            }
        };

        var orchestrator = new HybridAnalysisOrchestrator(
                props, creditService, new ProcessingConsentService(), new CloudPrivacySanitizer(),
                createGuard(props), spyProvider, new StructuredResponseValidator(mapper), mapper
        );

        String idemKey = UUID.randomUUID().toString();
        String leaseToken = UUID.randomUUID().toString();
        when(creditService.reserveCredit(eq(101L), eq(idemKey), anyString(), eq(SmartSnapAnalysisMode.DEEP_OBJECT)))
                .thenReturn(new CreditReservationResult(
                        CreditReservationResult.Outcome.RESERVED_NEW,
                        501L, leaseToken, SmartSnapRequestStatus.RESERVED, null, null, 9
                ));
        when(creditService.settleSuccess(eq(101L), eq(501L), eq(leaseToken), eq("gemini-3.5-flash-lite"), anyString()))
                .thenReturn(new CreditSettlementResult(true, 501L, SmartSnapRequestStatus.SUCCEEDED, null, 9));

        var req = new HybridAnalyzeRequest(
                SmartSnapAnalysisMode.DEEP_OBJECT,
                VALID_JPEG_B64,
                "Vinamilk 180ml it duong",
                "8934673100123",
                validConsent(),
                UUID.randomUUID().toString()
        );
        var resp1 = orchestrator.analyze(101L, List.of(idemKey), req);
        assertFalse(resp1.replayed());
        assertEquals("FAKE_QA", resp1.providerType());
        assertEquals("Vinamilk", resp1.structuredOutput().brand());
        assertEquals("180", resp1.structuredOutput().packageSize());
        assertEquals("ml", resp1.structuredOutput().packageUnit());
        assertEquals(9, resp1.creditsRemaining());
        assertEquals(1, providerCalls.get());

        String persistedJson = mapper.writeValueAsString(resp1);
        when(creditService.reserveCredit(eq(101L), eq(idemKey), anyString(), eq(SmartSnapAnalysisMode.DEEP_OBJECT)))
                .thenReturn(new CreditReservationResult(
                        CreditReservationResult.Outcome.REPLAYED_SUCCESS,
                        501L, null, SmartSnapRequestStatus.SUCCEEDED, persistedJson, null, 9
                ));
        var resp2 = orchestrator.analyze(101L, List.of(idemKey), req);
        assertTrue(resp2.replayed());
        assertEquals("Vinamilk", resp2.structuredOutput().brand());
        assertEquals(1, providerCalls.get());
    }

    @Test
    void releasesCreditOn429TimeoutBudgetGuardWithoutRetry() {
        var props = enabledFakeProps(10);
        var mapper = new ObjectMapper();
        var creditService = mock(SmartSnapCreditService.class);
        var orchestrator = new HybridAnalysisOrchestrator(
                props, creditService, new ProcessingConsentService(), new CloudPrivacySanitizer(),
                createGuard(props), new FakeGeminiProvider("gemini-3.5-flash-lite"),
                new StructuredResponseValidator(mapper), mapper
        );

        String k1 = UUID.randomUUID().toString();
        String l1 = UUID.randomUUID().toString();
        when(creditService.reserveCredit(eq(101L), eq(k1), anyString(), any()))
                .thenReturn(new CreditReservationResult(
                        CreditReservationResult.Outcome.RESERVED_NEW, 601L, l1, SmartSnapRequestStatus.RESERVED, null, null, 9
                ));
        var timeoutEx = assertThrows(SmartSnapHybridException.class, () ->
                orchestrator.analyze(101L, List.of(k1),
                        new HybridAnalyzeRequest(SmartSnapAnalysisMode.DEEP_OBJECT, VALID_JPEG_B64, "__qa_simulate_timeout__", null, validConsent())));
        assertEquals("PROVIDER_TIMEOUT", timeoutEx.errorCode());
        verify(creditService).settleUnknownOutcome(101L, 601L, l1, "PROVIDER_TIMEOUT");

        String k2 = UUID.randomUUID().toString();
        String l2 = UUID.randomUUID().toString();
        when(creditService.reserveCredit(eq(101L), eq(k2), anyString(), any()))
                .thenReturn(new CreditReservationResult(
                        CreditReservationResult.Outcome.RESERVED_NEW, 602L, l2, SmartSnapRequestStatus.RESERVED, null, null, 9
                ));
        var rateEx = assertThrows(SmartSnapHybridException.class, () ->
                orchestrator.analyze(101L, List.of(k2),
                        new HybridAnalyzeRequest(SmartSnapAnalysisMode.DEEP_OBJECT, VALID_JPEG_B64, "__qa_simulate_429__", null, validConsent())));
        assertEquals("PROVIDER_RATE_LIMITED", rateEx.errorCode());
        verify(creditService).settleFailure(101L, 602L, l2, "PROVIDER_RATE_LIMITED");

        String k3 = UUID.randomUUID().toString();
        String l3 = UUID.randomUUID().toString();
        when(creditService.reserveCredit(eq(101L), eq(k3), anyString(), any()))
                .thenReturn(new CreditReservationResult(
                        CreditReservationResult.Outcome.RESERVED_NEW, 603L, l3, SmartSnapRequestStatus.RESERVED, null, null, 9
                ));
        var cooldownEx = assertThrows(SmartSnapHybridException.class, () ->
                orchestrator.analyze(101L, List.of(k3),
                        new HybridAnalyzeRequest(SmartSnapAnalysisMode.DEEP_OBJECT, VALID_JPEG_B64, "Vinamilk", null, validConsent())));
        assertEquals("PROVIDER_COOLDOWN_ACTIVE", cooldownEx.errorCode());
        verify(creditService).settleFailure(101L, 603L, l3, "PROVIDER_COOLDOWN_ACTIVE");
    }

    @Test
    void geminiModeAbortsBeforeExternalCallWhenConsentOrPreDispatchPersistenceFails() {
        var mapper = new ObjectMapper();
        var props = new SmartSnapHybridProperties(
                true, SmartSnapHybridProperties.ProviderMode.GEMINI, false,
                "gemini-3.5-flash-lite", "dummy-key-never-logged", "https://generativelanguage.googleapis.com",
                5000, 15000, 1048576, 1024, 1200, 10, 200_000L, 200, 3, 3, 20, 60, false, "",
                "minimal", "America/Los_Angeles", "2026-12-v1", true, true, true, false
        );
        var creditService = mock(SmartSnapCreditService.class);
        var providerCalls = new AtomicInteger(0);
        DeepAnalysisProvider countingGemini = new GeminiDeepAnalysisProvider(props, mapper, java.net.http.HttpClient.newHttpClient()) {
            @Override
            public ProviderResult analyze(ProviderRequest request) {
                providerCalls.incrementAndGet();
                return super.analyze(request);
            }
        };

        // Missing MariaDB tables -> store throws HYBRID_DB_PERSISTENCE_UNAVAILABLE
        JdbcTemplate noTablesJdbc = mock(JdbcTemplate.class);
        when(noTablesJdbc.queryForObject(anyString(), any(Class.class))).thenReturn(0);
        var store = new AdaptiveProviderBudgetStore(noTablesJdbc, mapper, props);
        var guard = new ProviderBudgetGuard(store, props, Clock.systemUTC());
        var orchestrator = new HybridAnalysisOrchestrator(
                props, creditService, new ProcessingConsentService(), new CloudPrivacySanitizer(),
                guard, countingGemini, new StructuredResponseValidator(mapper), mapper
        );

        org.springframework.test.util.ReflectionTestUtils.setField(orchestrator, "approvedQaCropSha256", VALID_JPEG_SHA);
        String k = UUID.randomUUID().toString();
        String l = UUID.randomUUID().toString();
        when(creditService.reserveCredit(eq(101L), eq(k), anyString(), any()))
                .thenReturn(new CreditReservationResult(
                        CreditReservationResult.Outcome.RESERVED_NEW, 701L, l, SmartSnapRequestStatus.RESERVED, null, null, 9
                ));

        var ex = assertThrows(SmartSnapHybridException.class, () ->
                orchestrator.analyze(101L, List.of(k),
                        new HybridAnalyzeRequest(SmartSnapAnalysisMode.DEEP_OBJECT, VALID_JPEG_B64, null, null, validConsent(), UUID.randomUUID().toString())));
        assertEquals("HYBRID_DB_PERSISTENCE_UNAVAILABLE", ex.errorCode());
        assertEquals(0, providerCalls.get());
        verify(creditService).settleFailure(101L, 701L, l, "CONSENT_AUDIT_PERSISTENCE_FAILED");
    }

    @Test
    void geminiPayloadIncludesThinkingConfigTextBeforeImageZeroToolsAndNoApiKeyInUrl() {
        var mapper = new ObjectMapper();
        var props = new SmartSnapHybridProperties(
                true, SmartSnapHybridProperties.ProviderMode.GEMINI, false,
                "gemini-3.8-flash", "dummy-key-never-logged", "https://generativelanguage.googleapis.com",
                5000, 15000, 1048576, 1024, 1200, 5, 200_000L, 20, 2, 3, 20, 60, false, "",
                "low", "America/Los_Angeles", "2026-12-v1", true, true, true, false
        );
        var provider = new GeminiDeepAnalysisProvider(props, mapper, java.net.http.HttpClient.newHttpClient());
        String payload = provider.buildGenerateContentPayload(new DeepAnalysisProvider.ProviderRequest(
                SmartSnapAnalysisMode.DEEP_OBJECT,
                new byte[]{1, 2, 3},
                "image/jpeg",
                "a".repeat(64),
                "Vinamilk",
                "8934673100123"
        ));
        assertFalse(payload.contains("\"tools\""));
        assertFalse(payload.contains("googleSearch"));
        assertTrue(payload.contains("application/json"));
        assertTrue(payload.contains("responseSchema"));
        assertTrue(payload.contains("\"thinkingConfig\""));
        assertTrue(payload.contains("\"thinkingLevel\":\"LOW\""));
        assertTrue(payload.contains("\"includeThoughts\":false"));
        assertTrue(payload.indexOf("\"text\"") < payload.indexOf("\"inlineData\""));
    }
}
