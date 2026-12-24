package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.credit.SmartSnapAnalysisMode;
import java.time.Clock;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Persistent provider quota & abuse guard protecting Gemini Free Tier limits (RPM, TPM, RPD),
 * global concurrency, per-account rate caps, cooldown, and kill switch.
 * Reserves capacity BEFORE external HTTP dispatch and never refunds consumed RPM/RPD on late failure.
 * Uses Pacific Time (America/Los_Angeles) for Gemini daily RPD window alignment and decouples token budget from JPEG bytes.
 */
@Service
public class ProviderBudgetGuard {

    private final ProviderBudgetStore store;
    private final SmartSnapHybridProperties properties;
    private final Clock clock;

    @Autowired
    public ProviderBudgetGuard(ProviderBudgetStore store, SmartSnapHybridProperties properties) {
        this(store, properties, Clock.systemUTC());
    }

    ProviderBudgetGuard(ProviderBudgetStore store, SmartSnapHybridProperties properties, Clock clock) {
        this.store = store;
        this.properties = properties;
        this.clock = clock;
    }

    public record DispatchPermit(
            long userId,
            Instant reservedAt,
            int estimatedTokens,
            ProviderBudgetStore.BudgetSnapshot snapshotAfterReserve
    ) {}

    public DispatchPermit reserveForDispatch(long userId, int imageBytes) {
        if (properties.killSwitchActive()) {
            throw new SmartSnapHybridException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "HYBRID_KILL_SWITCH_ACTIVE",
                    "Cloud Hybrid AI is temporarily paused by kill switch"
            );
        }
        if (imageBytes <= 0 || imageBytes > properties.maxImageBytes()) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "IMAGE_SIZE_EXCEEDED",
                    "Image payload exceeds allowed cloud budget size"
            );
        }
        int estimatedTokens = estimateRequestTokens();
        Instant now = Instant.now(clock);
        ProviderBudgetStore.ReservationAttempt attempt = store.tryReserve(userId, estimatedTokens, properties, now);
        if (!attempt.granted()) {
            throw new SmartSnapHybridException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    attempt.rejectionCode(),
                    attempt.rejectionMessage(),
                    attempt.retryAfterSeconds()
            );
        }
        return new DispatchPermit(userId, now, estimatedTokens, attempt.snapshotAfter());
    }

    public void finishDispatch(DispatchPermit permit, Integer actualTotalTokens, boolean rateLimited429) {
        if (permit == null) {
            return;
        }
        store.finishDispatch(
                permit.userId(),
                permit.reservedAt(),
                permit.estimatedTokens(),
                actualTotalTokens,
                rateLimited429,
                properties.cooldownSecondsOn429(),
                Instant.now(clock)
        );
    }

    public ProviderBudgetStore.BudgetSnapshot currentSnapshot(long userId) {
        return store.readSnapshot(userId, Instant.now(clock));
    }

    public void recordDispatchPreState(
            long userId,
            long requestId,
            String clientRequestId,
            String providerType,
            String modelName,
            SmartSnapAnalysisMode mode,
            String sanitizedImageSha256,
            int sanitizedImageBytes,
            int estimatedTokens
    ) {
        int leaseSeconds = Math.max(30, (properties.readTimeoutMs() / 1000) + 15);
        store.recordDispatchPreState(new ProviderBudgetStore.DispatchPreStateRecord(
                userId,
                requestId,
                clientRequestId,
                providerType,
                modelName,
                mode,
                sanitizedImageSha256,
                sanitizedImageBytes,
                estimatedTokens,
                leaseSeconds
        ));
    }

    public void recordDispatchAudit(
            long userId,
            long requestId,
            String clientRequestId,
            String providerType,
            String modelName,
            SmartSnapAnalysisMode mode,
            String sanitizedImageSha256,
            int sanitizedImageBytes,
            int estimatedTokens,
            Integer actualInputTokens,
            Integer actualOutputTokens,
            Integer httpStatus,
            String dispatchStatus,
            String outcomeCode,
            long latencyMs
    ) {
        store.recordDispatchAudit(new ProviderBudgetStore.DispatchAuditRecord(
                userId,
                requestId,
                clientRequestId,
                providerType,
                modelName,
                mode,
                sanitizedImageSha256,
                sanitizedImageBytes,
                estimatedTokens,
                actualInputTokens,
                actualOutputTokens,
                httpStatus,
                dispatchStatus,
                outcomeCode,
                latencyMs
        ));
    }

    public void recordConsentAudit(
            long userId,
            long requestId,
            String clientRequestId,
            String cropSha256,
            String privacyNoticeVersion,
            boolean age18Confirmed,
            boolean cropPreviewConfirmed,
            boolean privacyNoticeAcknowledged
    ) {
        store.recordConsentAttestation(new ProviderBudgetStore.ConsentAuditRecord(
                userId,
                requestId,
                clientRequestId,
                cropSha256,
                privacyNoticeVersion,
                age18Confirmed,
                cropPreviewConfirmed,
                privacyNoticeAcknowledged
        ));
    }

    public int recoverStaleConcurrencySlots() {
        return store.recoverStaleDispatches();
    }

    public void verifyDraftOwnershipIfPresent(long userId, String clientRequestId) {
        store.verifyDraftOwnershipIfPresent(userId, clientRequestId);
    }

    /**
     * Conservative fixed ceiling decoupled from JPEG compressed byte size:
     * bounded cropped image tile + system/schema prompt budget + max output/thinking tokens.
     */
    int estimateRequestTokens() {
        return properties.estimatedTokensPerImage() + properties.maxOutputTokens();
    }
}
