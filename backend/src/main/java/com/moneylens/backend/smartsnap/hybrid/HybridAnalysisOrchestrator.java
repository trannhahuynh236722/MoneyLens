package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.credit.SmartSnapAnalysisMode;
import com.moneylens.backend.smartsnap.credit.SmartSnapCreditException;
import com.moneylens.backend.smartsnap.credit.SmartSnapCreditService;
import com.moneylens.backend.smartsnap.credit.SmartSnapRequestFingerprint;
import com.moneylens.backend.smartsnap.credit.SmartSnapRequestStatus;
import com.moneylens.backend.smartsnap.credit.dto.CreditReservationResult;
import com.moneylens.backend.smartsnap.credit.dto.CreditSettlementResult;
import com.moneylens.backend.smartsnap.hybrid.dto.GeminiStructuredOutput;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeRequest;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeResponse;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridStatusResponse;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Durable fail-closed Hybrid AI analysis orchestrator.
 * - Strictly separates DB transactions (reserve, pre-dispatch, settle) from the external provider HTTP call.
 * - Enforces crop-bound consent, draft ownership, and fail-closed DB persistence for real Gemini mode.
 * - Writes durable DISPATCHING state BEFORE external HTTP dispatch so crashes recover concurrency slots safely.
 * - Never auto-retries external provider calls or falls back to paid models.
 */
@Service
public class HybridAnalysisOrchestrator {

    private static final Pattern UUID_V4 = Pattern.compile(
            "^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$"
    );

    private final SmartSnapHybridProperties properties;
    private final SmartSnapCreditService creditService;
    private final ProcessingConsentService consentService;
    @org.springframework.beans.factory.annotation.Value("${moneylens.smartsnap.hybrid.approved-qa-crop-sha256:}")
    private String approvedQaCropSha256 = "";

    @org.springframework.beans.factory.annotation.Value("${moneylens.smartsnap.hybrid.qa-allowed-user-id:0}")
    private long qaAllowedUserId = 0L;

    @org.springframework.beans.factory.annotation.Value("${moneylens.smartsnap.hybrid.qa-oneshot-ledger-path:}")
    private String qaOneshotLedgerPath = "";

    @org.springframework.beans.factory.annotation.Value("${moneylens.smartsnap.hybrid.qa-allow-any-crop:false}")
    private boolean qaAllowAnyCrop = false;

    private final CloudPrivacySanitizer privacySanitizer;
    private final ProviderBudgetGuard budgetGuard;
    private final DeepAnalysisProvider provider;
    private final StructuredResponseValidator responseValidator;
    private final ObjectMapper objectMapper;

    public HybridAnalysisOrchestrator(
            SmartSnapHybridProperties properties,
            SmartSnapCreditService creditService,
            ProcessingConsentService consentService,
            CloudPrivacySanitizer privacySanitizer,
            ProviderBudgetGuard budgetGuard,
            DeepAnalysisProvider provider,
            StructuredResponseValidator responseValidator,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.creditService = creditService;
        this.consentService = consentService;
        this.privacySanitizer = privacySanitizer;
        this.budgetGuard = budgetGuard;
        this.provider = provider;
        this.responseValidator = responseValidator;
        this.objectMapper = objectMapper;
    }

    public HybridStatusResponse getStatus(long userId) {
        var snapshot = budgetGuard.currentSnapshot(userId);
        int effectiveRpm = properties.effectiveProjectRpmLimit();
        int effectiveRpd = properties.effectiveProjectRpdLimit();
        int projectRpdRemaining = Math.max(0, effectiveRpd - snapshot.projectDayCount());
        int accountDailyRemaining = Math.max(0, properties.perAccountDailyLimit() - snapshot.accountDayCount());

        Integer creditsRemaining = null;
        try {
            creditsRemaining = creditService.getCreditSummary(userId).remainingCredits();
        } catch (SmartSnapCreditException ignored) {
            // Credits module disabled or user not yet initialized; keep status endpoint side-effect-free.
        }

        boolean isRealGemini = properties.providerMode() == SmartSnapHybridProperties.ProviderMode.GEMINI;
        QaOneShotLedgerGuard oneShotGuard = isRealGemini
                ? new QaOneShotLedgerGuard(qaAllowedUserId, qaOneshotLedgerPath)
                : null;
        boolean ready = properties.enabled() && !properties.killSwitchActive() && provider.isAvailable()
                && (oneShotGuard == null || oneShotGuard.isStatusReady(userId));
        if (oneShotGuard != null && !oneShotGuard.isStatusReady(userId)) {
            projectRpdRemaining = 0;
        }
        String notice = !properties.enabled()
                ? "Phân tích sâu AI Cloud đang tắt trên máy chủ; ứng dụng ưu tiên Quick Scan và Product Memory."
                : properties.killSwitchActive()
                ? "Phân tích sâu AI Cloud đang tạm dừng qua Kill Switch."
                : !provider.isAvailable()
                ? "Provider Gemini Free Tier chưa sẵn sàng hoặc chưa xác minh hạn mức; sử dụng AI cục bộ trên thiết bị."
                : "FAKE_QA".equals(provider.providerType())
                ? "CẢNH BÁO QA: Đang chạy chế độ kiểm thử FAKE_QA (không phải Google Gemini thật)."
                : "Sẵn sàng phân tích bổ sung bằng " + provider.modelName() + " (khi bạn đồng ý gửi vùng ảnh đã cắt).";

        return new HybridStatusResponse(
                properties.enabled(),
                ready,
                provider.providerType(),
                provider.modelName(),
                properties.killSwitchActive(),
                true,
                properties.maxImageBytes(),
                effectiveRpm,
                effectiveRpd,
                projectRpdRemaining,
                accountDailyRemaining,
                creditsRemaining,
                notice
        );
    }

    public HybridAnalyzeResponse analyze(
            long userId,
            List<String> idempotencyKeyHeaders,
            HybridAnalyzeRequest request
    ) {
        // Step 1-2: Feature flag, kill switch, provider readiness, Idempotency-Key & request shape
        if (!properties.enabled() || properties.killSwitchActive() || !provider.isAvailable()) {
            throw new SmartSnapHybridException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    properties.killSwitchActive() ? "HYBRID_KILL_SWITCH_ACTIVE" : "HYBRID_ANALYSIS_DISABLED",
                    "Cloud Hybrid AI is currently unavailable; please continue with local Quick Scan and Product Memory"
            );
        }
        String idempotencyKey = validateIdempotencyHeader(idempotencyKeyHeaders);
        if (request == null || request.analysisMode() == null) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_ANALYSIS_MODE",
                    "analysisMode is required"
            );
        }
        SmartSnapAnalysisMode mode = request.analysisMode();
        boolean isRealGemini = properties.providerMode() == SmartSnapHybridProperties.ProviderMode.GEMINI;

        // Step 3: Sanitize image & hints BEFORE decoding oversized Base64 or touching DB/network (fail-closed)
        CloudPrivacySanitizer.SanitizedCloudPayload sanitized = privacySanitizer.sanitizeAndValidate(
                request.croppedImageBase64(),
                request.ocrHint(),
                request.barcodeHint(),
                properties.maxImageBytes()
        );

        // Step 4: Explicit consent + age >= 18 + crop SHA-256 + privacyNoticeVersion binding + separation from SS-04
        consentService.validateOrThrow(
                request.consent(),
                request.clientRequestId(),
                sanitized.rawUploadSha256Hex(),
                properties.privacyNoticeVersion(),
                isRealGemini
        );

        if (isRealGemini && !qaAllowAnyCrop) {
            new QaOneShotLedgerGuard(qaAllowedUserId, qaOneshotLedgerPath).assertUserAllowed(userId);
            boolean hashApproved = !approvedQaCropSha256.isBlank() && java.util.Arrays.stream(approvedQaCropSha256.split(","))
                    .map(s -> s.trim().toLowerCase(java.util.Locale.ROOT))
                    .filter(s -> !s.isEmpty())
                    .anyMatch(approved -> approved.equals(sanitized.rawUploadSha256Hex()) || approved.equals(sanitized.sha256Hex()));
            if (sanitized.ocrHint() != null || sanitized.barcodeHint() != null || !hashApproved) {
                throw new SmartSnapHybridException(HttpStatus.FORBIDDEN, "CROP_NOT_APPROVED_FOR_REAL_PROVIDER",
                        "Real Gemini is limited to separately approved QA image hashes without text hints");
            }
        }

        // Step 5: Verify scan draft ownership when linked to a client_uuid in DB
        budgetGuard.verifyDraftOwnershipIfPresent(userId, request.clientRequestId());

        // Step 6: Compute unambiguous canonical SHA-256 fingerprint
        String fingerprint = SmartSnapRequestFingerprint.compute(
                userId,
                mode,
                sanitized.sha256Hex(),
                sanitized.ocrHint(),
                sanitized.barcodeHint()
        );

        // Step 7-8: Short DB Transaction 1 — Reserve user credit + lease fencing (no HTTP inside DB tx)
        CreditReservationResult reservation;
        try {
            reservation = creditService.reserveCredit(userId, idempotencyKey, fingerprint, mode);
        } catch (SmartSnapCreditException ex) {
            throw mapCreditException(ex);
        }

        if (reservation.outcome() == CreditReservationResult.Outcome.REPLAYED_SUCCESS) {
            return parseReplayedSuccess(reservation);
        }
        if (reservation.outcome() == CreditReservationResult.Outcome.REPLAYED_FAILURE) {
            throw mapReplayedFailure(reservation);
        }

        long requestId = reservation.requestId();
        String leaseToken = reservation.leaseToken();
        String boundCropSha = (request.consent().cropSha256() != null && !request.consent().cropSha256().isBlank())
                ? request.consent().cropSha256().trim().toLowerCase(java.util.Locale.ROOT)
                : sanitized.rawUploadSha256Hex();
        String boundNoticeVersion = (request.consent().privacyNoticeVersion() != null && !request.consent().privacyNoticeVersion().isBlank())
                ? request.consent().privacyNoticeVersion().trim()
                : properties.privacyNoticeVersion();

        // Step 9: Mandatory consent audit persistence (fail-closed in GEMINI mode)
        try {
            budgetGuard.recordConsentAudit(
                    userId,
                    requestId,
                    request.clientRequestId(),
                    boundCropSha,
                    boundNoticeVersion,
                    request.consent().age18Confirmed(),
                    request.consent().cropPreviewConfirmed(),
                    request.consent().privacyNoticeAcknowledged()
            );
        } catch (Exception ex) {
            safeSettleFailure(userId, requestId, leaseToken, "CONSENT_AUDIT_PERSISTENCE_FAILED");
            if (ex instanceof SmartSnapHybridException hybridEx) {
                throw hybridEx;
            }
            throw new SmartSnapHybridException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "CONSENT_AUDIT_PERSISTENCE_FAILED",
                    "Failed to persist mandatory privacy consent audit; external AI call aborted"
            );
        }

        // Step 10: Pre-dispatch persistent budget & concurrency guard
        final ProviderBudgetGuard.DispatchPermit permit;
        try {
            permit = budgetGuard.reserveForDispatch(userId, sanitized.imageBytes().length);
        } catch (SmartSnapHybridException guardEx) {
            safeSettleFailure(userId, requestId, leaseToken, guardEx.errorCode());
            throw guardEx;
        }

        // Step 11: Durable pre-dispatch state ('DISPATCHING') written BEFORE external HTTP call
        try {
            budgetGuard.recordDispatchPreState(
                    userId,
                    requestId,
                    request.clientRequestId(),
                    provider.providerType(),
                    provider.modelName(),
                    mode,
                    sanitized.sha256Hex(),
                    sanitized.imageBytes().length,
                    permit.estimatedTokens()
            );
        } catch (Exception preStateEx) {
            budgetGuard.finishDispatch(permit, null, false);
            safeSettleFailure(userId, requestId, leaseToken, "PRE_DISPATCH_PERSISTENCE_FAILED");
            if (preStateEx instanceof SmartSnapHybridException hybridEx) {
                throw hybridEx;
            }
            throw new SmartSnapHybridException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "PRE_DISPATCH_PERSISTENCE_FAILED",
                    "Failed to persist pre-dispatch state; external AI call aborted"
            );
        }

        // Step 12: Single external provider call (NO DB transaction held open, ZERO auto-retries)
        QaOneShotLedgerGuard activeOneShotGuard = isRealGemini
                ? new QaOneShotLedgerGuard(qaAllowedUserId, qaOneshotLedgerPath)
                : null;
        if (activeOneShotGuard != null) {
            try {
                activeOneShotGuard.reserveBeforeDispatch(
                        userId, sanitized.rawUploadSha256Hex(), sanitized.sha256Hex(), idempotencyKey
                );
            } catch (SmartSnapHybridException oneshotEx) {
                budgetGuard.finishDispatch(permit, null, false);
                safeSettleFailure(userId, requestId, leaseToken, oneshotEx.errorCode());
                throw oneshotEx;
            }
        }
        DeepAnalysisProvider.ProviderResult providerResult;
        boolean rateLimited429 = false;
        Integer actualTotalTokens = null;
        try {
            providerResult = provider.analyze(new DeepAnalysisProvider.ProviderRequest(
                    mode,
                    sanitized.imageBytes(),
                    sanitized.mimeType(),
                    sanitized.sha256Hex(),
                    sanitized.ocrHint(),
                    sanitized.barcodeHint()
            ));
            if (providerResult instanceof DeepAnalysisProvider.ProviderResult.Success ok) {
                if (ok.inputTokens() != null || ok.outputTokens() != null) {
                    actualTotalTokens = (ok.inputTokens() == null ? 0 : ok.inputTokens())
                            + (ok.outputTokens() == null ? 0 : ok.outputTokens());
                }
                if (activeOneShotGuard != null) {
                    activeOneShotGuard.closeLedger("DISPATCHED_SUCCESS", ok.httpStatus(), ok.latencyMs(), actualTotalTokens, null);
                }
            } else if (providerResult instanceof DeepAnalysisProvider.ProviderResult.Failure fail) {
                rateLimited429 = fail.kind() == DeepAnalysisProvider.FailureKind.RATE_LIMITED_429;
                if (activeOneShotGuard != null) {
                    activeOneShotGuard.closeLedger("DISPATCHED_FAILED_CLOSED", fail.httpStatus(), fail.latencyMs(), null, fail.errorCode());
                }
            }
        } catch (RuntimeException unexpectedEx) {
            if (activeOneShotGuard != null) {
                activeOneShotGuard.closeLedger("DISPATCHED_FAILED_CLOSED", 502, 0L, null, "PROVIDER_UNEXPECTED_RUNTIME");
            }
            budgetGuard.finishDispatch(permit, null, false);
            safeRecordDispatchAudit(userId, requestId, request.clientRequestId(), mode, sanitized,
                    permit.estimatedTokens(), null, null, 502, "UNCERTAIN", "PROVIDER_UNEXPECTED_RUNTIME", 0L);
            safeSettleUnknown(userId, requestId, leaseToken, "PROVIDER_UNEXPECTED_RUNTIME");
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_GATEWAY,
                    "PROVIDER_UNEXPECTED_ERROR",
                    "Cloud AI failed unexpectedly; credit was released"
            );
        }

        budgetGuard.finishDispatch(permit, actualTotalTokens, rateLimited429);

        // Step 13-16: Validate output & settle credit in short DB Transaction 2 (never refunds provider quota)
        if (providerResult instanceof DeepAnalysisProvider.ProviderResult.Failure fail) {
            boolean uncertain = fail.kind() == DeepAnalysisProvider.FailureKind.TIMEOUT_UNCERTAIN
                    || fail.kind() == DeepAnalysisProvider.FailureKind.NETWORK_UNCERTAIN;
            safeRecordDispatchAudit(userId, requestId, request.clientRequestId(), mode, sanitized,
                    permit.estimatedTokens(), null, null, fail.httpStatus(),
                    uncertain ? "UNCERTAIN" : "FAILED", fail.errorCode(), fail.latencyMs());
            if (uncertain) {
                safeSettleUnknown(userId, requestId, leaseToken, fail.errorCode());
            } else {
                safeSettleFailure(userId, requestId, leaseToken, fail.errorCode());
            }
            throw mapProviderFailure(fail);
        }

        DeepAnalysisProvider.ProviderResult.Success success = (DeepAnalysisProvider.ProviderResult.Success) providerResult;
        StructuredResponseValidator.ValidationOutcome validation =
                responseValidator.validateRawJson(success.rawJsonText(), success.finishReason());

        if (!validation.accepted()) {
            safeRecordDispatchAudit(userId, requestId, request.clientRequestId(), mode, sanitized,
                    permit.estimatedTokens(), success.inputTokens(), success.outputTokens(),
                    success.httpStatus(), "FAILED", validation.errorCode(), success.latencyMs());
            safeSettleFailure(userId, requestId, leaseToken, validation.errorCode());
            throw new SmartSnapHybridException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    validation.errorCode(),
                    validation.errorMessage()
            );
        }

        GeminiStructuredOutput structured = validation.output();
        var postSnapshot = budgetGuard.currentSnapshot(userId);
        int rpdRemaining = Math.max(0, properties.effectiveProjectRpdLimit() - postSnapshot.projectDayCount());

        HybridAnalyzeResponse provisional = new HybridAnalyzeResponse(
                requestId,
                false,
                mode,
                SmartSnapRequestStatus.SUCCEEDED,
                provider.providerType(),
                provider.modelName(),
                structured,
                Math.max(0, reservation.remainingCredits()),
                rpdRemaining,
                structured.warnings()
        );

        String resultJson = objectMapper.writeValueAsString(provisional);
        CreditSettlementResult settlement;
        try {
            settlement = creditService.settleSuccess(userId, requestId, leaseToken, provider.modelName(), resultJson);
        } catch (SmartSnapCreditException ex) {
            safeRecordDispatchAudit(userId, requestId, request.clientRequestId(), mode, sanitized,
                    permit.estimatedTokens(), success.inputTokens(), success.outputTokens(),
                    success.httpStatus(), "UNCERTAIN", ex.errorCode(), success.latencyMs());
            throw mapCreditException(ex);
        }

        String finalDispatchStatus = settlement.authoritativeStatus() == SmartSnapRequestStatus.SUCCEEDED
                ? "SUCCEEDED"
                : "FAILED";
        safeRecordDispatchAudit(userId, requestId, request.clientRequestId(), mode, sanitized,
                permit.estimatedTokens(), success.inputTokens(), success.outputTokens(),
                success.httpStatus(), finalDispatchStatus, settlement.authoritativeStatus().name(), success.latencyMs());

        if (settlement.authoritativeStatus() != SmartSnapRequestStatus.SUCCEEDED) {
            throw new SmartSnapHybridException(
                    HttpStatus.GATEWAY_TIMEOUT,
                    settlement.recordedFailureCode() != null ? settlement.recordedFailureCode() : "LEASE_EXPIRED_LATE_RESPONSE",
                    "Cloud AI analysis finished after reservation lease expired; credit was automatically released"
            );
        }

        return new HybridAnalyzeResponse(
                requestId,
                false,
                mode,
                SmartSnapRequestStatus.SUCCEEDED,
                provider.providerType(),
                provider.modelName(),
                structured,
                settlement.remainingCredits(),
                rpdRemaining,
                structured.warnings()
        );
    }

    private HybridAnalyzeResponse parseReplayedSuccess(CreditReservationResult reservation) {
        try {
            HybridAnalyzeResponse saved = objectMapper.readValue(reservation.replayedResultJson(), HybridAnalyzeResponse.class);
            return new HybridAnalyzeResponse(
                    reservation.requestId(),
                    true,
                    saved.analysisMode(),
                    SmartSnapRequestStatus.SUCCEEDED,
                    saved.providerType(),
                    saved.modelName(),
                    saved.structuredOutput(),
                    reservation.remainingCredits(),
                    saved.projectRpdRemaining(),
                    saved.warnings()
            );
        } catch (Exception ex) {
            throw new SmartSnapHybridException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "REPLAY_PAYLOAD_CORRUPTED",
                    "Saved analysis replay payload could not be decoded"
            );
        }
    }

    private void safeSettleFailure(long userId, long requestId, String leaseToken, String code) {
        try {
            creditService.settleFailure(userId, requestId, leaseToken, code);
        } catch (Exception ignored) {
            // Recovery worker will reclaim expired RESERVED request if settlement transaction fails transiently.
        }
    }

    private void safeSettleUnknown(long userId, long requestId, String leaseToken, String code) {
        try {
            creditService.settleUnknownOutcome(userId, requestId, leaseToken, code);
        } catch (Exception ignored) {
            // Recovery worker will reclaim expired RESERVED request if settlement transaction fails transiently.
        }
    }

    private void safeRecordDispatchAudit(
            long userId,
            long requestId,
            String clientRequestId,
            SmartSnapAnalysisMode mode,
            CloudPrivacySanitizer.SanitizedCloudPayload sanitized,
            int estimatedTokens,
            Integer inputTokens,
            Integer outputTokens,
            Integer httpStatus,
            String dispatchStatus,
            String outcomeCode,
            long latencyMs
    ) {
        try {
            budgetGuard.recordDispatchAudit(
                    userId,
                    requestId,
                    clientRequestId,
                    provider.providerType(),
                    provider.modelName(),
                    mode,
                    sanitized.sha256Hex(),
                    sanitized.imageBytes().length,
                    estimatedTokens,
                    inputTokens,
                    outputTokens,
                    httpStatus,
                    dispatchStatus,
                    outcomeCode,
                    latencyMs
            );
        } catch (Exception ignored) {
            // Handled via fail-closed check in pre-dispatch for GEMINI mode.
        }
    }

    private static SmartSnapHybridException mapCreditException(SmartSnapCreditException ex) {
        return new SmartSnapHybridException(ex.status(), ex.errorCode(), ex.getMessage());
    }

    private static SmartSnapHybridException mapReplayedFailure(CreditReservationResult reservation) {
        String code = reservation.recordedFailureCode() != null ? reservation.recordedFailureCode() : reservation.status().name();
        HttpStatus status = switch (reservation.status()) {
            case EXPIRED, UNKNOWN_OUTCOME -> HttpStatus.GATEWAY_TIMEOUT;
            default -> HttpStatus.CONFLICT;
        };
        return new SmartSnapHybridException(
                status,
                code,
                "Idempotent request previously ended with status " + reservation.status().name()
        );
    }

    private SmartSnapHybridException mapProviderFailure(DeepAnalysisProvider.ProviderResult.Failure fail) {
        return switch (fail.kind()) {
            case RATE_LIMITED_429 -> new SmartSnapHybridException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    fail.errorCode(),
                    fail.message(),
                    properties.cooldownSecondsOn429()
            );
            case TIMEOUT_UNCERTAIN -> new SmartSnapHybridException(
                    HttpStatus.GATEWAY_TIMEOUT,
                    fail.errorCode(),
                    fail.message()
            );
            case NETWORK_UNCERTAIN, UPSTREAM_ERROR -> new SmartSnapHybridException(
                    HttpStatus.BAD_GATEWAY,
                    fail.errorCode(),
                    fail.message()
            );
            case SAFETY_OR_POLICY_BLOCKED, INVALID_OR_EMPTY_RESPONSE -> new SmartSnapHybridException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    fail.errorCode(),
                    fail.message()
            );
            case BILLING_REQUIRED_402, DISABLED -> new SmartSnapHybridException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    fail.errorCode(),
                    fail.message()
            );
        };
    }

    private static String validateIdempotencyHeader(List<String> values) {
        if (values == null || values.isEmpty()) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "MISSING_IDEMPOTENCY_KEY",
                    "Idempotency-Key header is required"
            );
        }
        if (values.size() != 1) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "DUPLICATE_IDEMPOTENCY_HEADER",
                    "Exactly one Idempotency-Key header is required"
            );
        }
        String key = values.get(0) == null ? "" : values.get(0).trim();
        if (!UUID_V4.matcher(key).matches()) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must be a valid lowercase UUID v4"
            );
        }
        return key;
    }
}
