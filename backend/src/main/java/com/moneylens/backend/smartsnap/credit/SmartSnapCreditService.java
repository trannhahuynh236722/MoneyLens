package com.moneylens.backend.smartsnap.credit;

import com.moneylens.backend.smartsnap.credit.dto.CreditHistoryResponse;
import com.moneylens.backend.smartsnap.credit.dto.CreditReservationResult;
import com.moneylens.backend.smartsnap.credit.dto.CreditSettlementResult;
import com.moneylens.backend.smartsnap.credit.dto.CreditSummaryResponse;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Core Smart Snap credit accounting service.
 * Public endpoints expose read-only summary/history and explicit initialization only;
 * reserve/settle/purge operations are strictly internal service methods.
 */
@Service
public class SmartSnapCreditService {

    private static final Pattern UUID_V4 = Pattern.compile(
            "^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$"
    );
    private static final Pattern SHA256_HEX = Pattern.compile("^[0-9a-f]{64}$");

    private final SmartSnapCreditRepository repository;
    private final SmartSnapCreditProperties properties;

    public SmartSnapCreditService(
            SmartSnapCreditRepository repository,
            SmartSnapCreditProperties properties
    ) {
        this.repository = repository;
        this.properties = properties;
    }

    /** Side-effect-free read-only summary. Never creates grants or mutates DB state. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CreditSummaryResponse getCreditSummary(long userId) {
        requireEnabled();
        var user = repository.findUserStatusReadOnly(userId)
                .orElseThrow(() -> new SmartSnapCreditException(
                        HttpStatus.UNAUTHORIZED,
                        "INVALID_AUTHENTICATED_USER",
                        "Authenticated user account not found"
                ));

        var grant = repository.findLifetimeGrant(userId);
        if (grant.isEmpty()) {
            return new CreditSummaryResponse(
                    false,
                    user.isEligible(),
                    0,
                    0,
                    0,
                    0,
                    false
            );
        }

        if (!repository.existsGrantLedgerEntry(userId, grant.get().grantId())) {
            throw new SmartSnapCreditException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "CREDIT_LEDGER_INCONSISTENT",
                    "Entitlement grant exists without matching GRANT ledger entry"
            );
        }

        var balance = repository.readBalanceSnapshot(userId);
        validateBalanceInvariants(balance);
        boolean deepAvailable = properties.geminiConfigured() && user.isEligible() && balance.remainingCredits() > 0;
        return new CreditSummaryResponse(
                true,
                false,
                balance.lifetimeGranted(),
                balance.remainingCredits(),
                balance.reservedCredits(),
                balance.usedCredits(),
                deepAvailable
        );
    }

    /** Bounded read-only history strictly scoped to the authenticated user. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CreditHistoryResponse getCreditHistory(long userId, Integer requestedLimit) {
        requireEnabled();
        repository.findUserStatusReadOnly(userId)
                .orElseThrow(() -> new SmartSnapCreditException(
                        HttpStatus.UNAUTHORIZED,
                        "INVALID_AUTHENTICATED_USER",
                        "Authenticated user account not found"
                ));

        int effectiveLimit = requestedLimit == null
                ? properties.defaultHistoryLimit()
                : Math.min(Math.max(requestedLimit, 1), properties.maxHistoryLimit());

        var rows = repository.findLedgerHistory(userId, effectiveLimit + 1);
        boolean hasMore = rows.size() > effectiveLimit;
        var bounded = hasMore ? rows.subList(0, effectiveLimit) : rows;
        return new CreditHistoryResponse(bounded, effectiveLimit, hasMore);
    }

    /**
     * Internal atomic credit reservation with persistent idempotency and lease fencing.
     * Acquires users(user_id) FOR UPDATE first to guarantee consistent locking order and prevent overspending.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CreditReservationResult reserveCredit(
            long userId,
            String idempotencyKey,
            String requestFingerprint,
            SmartSnapAnalysisMode mode
    ) {
        return reserveCreditWithLease(userId, idempotencyKey, requestFingerprint, mode, properties.leaseSeconds());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CreditReservationResult reserveCreditWithLease(
            long userId,
            String idempotencyKey,
            String requestFingerprint,
            SmartSnapAnalysisMode mode,
            int leaseSeconds
    ) {
        requireEnabled();
        validateIdempotencyKey(idempotencyKey);
        validateFingerprint(requestFingerprint);
        if (mode == null) {
            throw new SmartSnapCreditException(HttpStatus.BAD_REQUEST, "INVALID_ANALYSIS_MODE", "Analysis mode is required");
        }
        if (leaseSeconds <= 0) {
            throw new SmartSnapCreditException(HttpStatus.BAD_REQUEST, "INVALID_LEASE_DURATION", "Lease duration must be positive");
        }

        var user = repository.lockUserForUpdate(userId)
                .orElseThrow(() -> new SmartSnapCreditException(
                        HttpStatus.UNAUTHORIZED,
                        "INVALID_AUTHENTICATED_USER",
                        "Authenticated user account not found"
                ));
        if (!user.isEligible()) {
            throw new SmartSnapCreditException(
                    HttpStatus.FORBIDDEN,
                    "ACCOUNT_INELIGIBLE",
                    "Account is not eligible for Smart Snap analysis"
            );
        }

        var existingOpt = repository.findRequestByUserAndIdempotencyKeyForUpdate(userId, idempotencyKey);
        if (existingOpt.isPresent()) {
            var existing = existingOpt.get();
            if (!existing.requestFingerprint().equals(requestFingerprint)) {
                throw new SmartSnapCreditException(
                        HttpStatus.CONFLICT,
                        "IDEMPOTENCY_PAYLOAD_MISMATCH",
                        "Idempotency key was already used with a different request payload"
                );
            }

            if (existing.status() == SmartSnapRequestStatus.SUCCEEDED) {
                if (existing.resultPurged()) {
                    throw new SmartSnapCreditException(
                            HttpStatus.GONE,
                            "RESULT_EXPIRED",
                            "Analysis result payload has been purged and cannot be replayed"
                    );
                }
                int remaining = repository.readBalanceSnapshot(userId).remainingCredits();
                return new CreditReservationResult(
                        CreditReservationResult.Outcome.REPLAYED_SUCCESS,
                        existing.requestId(),
                        null,
                        SmartSnapRequestStatus.SUCCEEDED,
                        existing.resultJson(),
                        null,
                        remaining
                );
            }

            if (existing.status() == SmartSnapRequestStatus.RESERVED) {
                if (!existing.leaseExpiredByDbClock()) {
                    throw new SmartSnapCreditException(
                            HttpStatus.CONFLICT,
                            "REQUEST_IN_PROGRESS",
                            "An analysis request with this idempotency key is currently in progress"
                    );
                }
                // Lease has expired according to DB clock: settle it to EXPIRED + RELEASE (+1) atomically.
                int updated = repository.transitionExpiredReservation(
                        existing.requestId(), userId, "LEASE_EXPIRED"
                );
                if (updated == 1) {
                    repository.insertReleaseLedgerEntry(userId, existing.requestId());
                }
                int remaining = repository.readBalanceSnapshot(userId).remainingCredits();
                return new CreditReservationResult(
                        CreditReservationResult.Outcome.REPLAYED_FAILURE,
                        existing.requestId(),
                        null,
                        SmartSnapRequestStatus.EXPIRED,
                        null,
                        "LEASE_EXPIRED",
                        remaining
                );
            }

            // Terminal failure states (FAILED, EXPIRED, UNKNOWN_OUTCOME): replay without redispatching.
            int remaining = repository.readBalanceSnapshot(userId).remainingCredits();
            return new CreditReservationResult(
                    CreditReservationResult.Outcome.REPLAYED_FAILURE,
                    existing.requestId(),
                    null,
                    existing.status(),
                    null,
                    existing.failureCode(),
                    remaining
            );
        }

        // Verify entitlement exists before reserving (auto-initialize if missing).
        var grant = repository.findLifetimeGrant(userId);
        if (grant.isEmpty()) {
            ensureEntitlementInitialized(userId);
            grant = repository.findLifetimeGrant(userId);
            if (grant.isEmpty()) {
                throw new SmartSnapCreditException(
                        HttpStatus.CONFLICT,
                        "ENTITLEMENT_NOT_INITIALIZED",
                        "Smart Snap credit entitlement must be initialized before reserving credits"
                );
            }
        }

        var balance = repository.readBalanceSnapshot(userId);
        validateBalanceInvariants(balance);
        if (balance.remainingCredits() < 1) {
            throw new SmartSnapCreditException(
                    HttpStatus.FORBIDDEN,
                    "CREDITS_EXHAUSTED",
                    "No Smart Snap Deep Analysis credits remaining"
            );
        }

        String leaseToken = UUID.randomUUID().toString();
        long requestId = repository.insertReservedRequest(
                userId,
                idempotencyKey,
                requestFingerprint,
                mode,
                leaseToken,
                leaseSeconds
        );
        repository.insertReserveLedgerEntry(userId, requestId);

        int updatedRemaining = balance.remainingCredits() - 1;
        return new CreditReservationResult(
                CreditReservationResult.Outcome.RESERVED_NEW,
                requestId,
                leaseToken,
                SmartSnapRequestStatus.RESERVED,
                null,
                null,
                updatedRemaining
        );
    }

    /**
     * Internal atomic success settlement.
     * Enforces owner, RESERVED status, matching lease token, AND non-expired lease by DB clock.
     * If a late response arrives after lease expiration (even before recovery ran), it is expired and released.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CreditSettlementResult settleSuccess(
            long userId,
            long requestId,
            String leaseToken,
            String modelName,
            String resultJson
    ) {
        requireEnabled();
        if (resultJson == null || resultJson.isBlank()) {
            throw new SmartSnapCreditException(HttpStatus.BAD_REQUEST, "INVALID_RESULT_PAYLOAD", "Result JSON is required");
        }
        lockUserOrThrow(userId);

        var existing = repository.findRequestByIdAndUserForUpdate(requestId, userId)
                .orElseThrow(() -> new SmartSnapCreditException(
                        HttpStatus.NOT_FOUND,
                        "ANALYSIS_REQUEST_NOT_FOUND",
                        "Analysis request not found"
                ));

        if (existing.status().isTerminal()) {
            int remaining = repository.readBalanceSnapshot(userId).remainingCredits();
            return new CreditSettlementResult(false, requestId, existing.status(), existing.failureCode(), remaining);
        }

        int updated = repository.transitionReservedToSucceededIfLeaseValid(
                requestId, userId, leaseToken, modelName, resultJson
        );
        if (updated == 1) {
            repository.insertCommitLedgerEntry(userId, requestId);
            int remaining = repository.readBalanceSnapshot(userId).remainingCredits();
            return new CreditSettlementResult(true, requestId, SmartSnapRequestStatus.SUCCEEDED, null, remaining);
        }

        // Zero rows affected while request was RESERVED -> either wrong lease token or lease expired
        // (including across a 1-second MariaDB UTC_TIMESTAMP() tick between SELECT and UPDATE).
        if (!existing.leaseToken().equals(leaseToken)) {
            throw new SmartSnapCreditException(
                    HttpStatus.CONFLICT,
                    "INVALID_LEASE_TOKEN",
                    "Settlement lease token does not match the active reservation"
            );
        }

        int expired = repository.transitionExpiredReservation(requestId, userId, "LEASE_EXPIRED_LATE_RESPONSE");
        if (expired == 1) {
            repository.insertReleaseLedgerEntry(userId, requestId);
            int remaining = repository.readBalanceSnapshot(userId).remainingCredits();
            return new CreditSettlementResult(false, requestId, SmartSnapRequestStatus.EXPIRED, "LEASE_EXPIRED_LATE_RESPONSE", remaining);
        }

        throw new SmartSnapCreditException(
                HttpStatus.CONFLICT,
                "LEASE_TRANSITION_FAILED",
                "Active reservation could not be settled"
        );
    }

    /** Internal atomic failure settlement: restores exactly one credit via RELEASE (+1). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CreditSettlementResult settleFailure(
            long userId,
            long requestId,
            String leaseToken,
            String failureCode
    ) {
        return settleNonSuccess(userId, requestId, leaseToken, SmartSnapRequestStatus.FAILED, failureCode);
    }

    /** Internal atomic unknown-outcome settlement: restores user credit via RELEASE (+1). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CreditSettlementResult settleUnknownOutcome(
            long userId,
            long requestId,
            String leaseToken,
            String failureCode
    ) {
        return settleNonSuccess(userId, requestId, leaseToken, SmartSnapRequestStatus.UNKNOWN_OUTCOME, failureCode);
    }

    /** Purges sensitive result JSON while retaining idempotency metadata and ledger integrity. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean purgeResultPayload(long userId, long requestId) {
        requireEnabled();
        lockUserOrThrow(userId);
        return repository.purgeResultPayload(requestId, userId) == 1;
    }

    private CreditSettlementResult settleNonSuccess(
            long userId,
            long requestId,
            String leaseToken,
            SmartSnapRequestStatus targetStatus,
            String failureCode
    ) {
        requireEnabled();
        String safeCode = (failureCode == null || failureCode.isBlank()) ? targetStatus.name() : failureCode.trim();
        lockUserOrThrow(userId);

        var existing = repository.findRequestByIdAndUserForUpdate(requestId, userId)
                .orElseThrow(() -> new SmartSnapCreditException(
                        HttpStatus.NOT_FOUND,
                        "ANALYSIS_REQUEST_NOT_FOUND",
                        "Analysis request not found"
                ));

        if (existing.status().isTerminal()) {
            int remaining = repository.readBalanceSnapshot(userId).remainingCredits();
            return new CreditSettlementResult(false, requestId, existing.status(), existing.failureCode(), remaining);
        }

        int updated = repository.transitionReservedToFailureOrUnknown(
                requestId, userId, leaseToken, targetStatus, safeCode
        );
        if (updated == 1) {
            repository.insertReleaseLedgerEntry(userId, requestId);
            int remaining = repository.readBalanceSnapshot(userId).remainingCredits();
            return new CreditSettlementResult(true, requestId, targetStatus, safeCode, remaining);
        }

        throw new SmartSnapCreditException(
                HttpStatus.CONFLICT,
                "INVALID_LEASE_TOKEN",
                "Settlement lease token does not match the active reservation"
        );
    }

    private void lockUserOrThrow(long userId) {
        repository.lockUserForUpdate(userId)
                .orElseThrow(() -> new SmartSnapCreditException(
                        HttpStatus.UNAUTHORIZED,
                        "INVALID_AUTHENTICATED_USER",
                        "Authenticated user account not found"
                ));
    }

    private void requireEnabled() {
        if (!properties.enabled()) {
            throw new SmartSnapCreditException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "SMART_SNAP_DISABLED",
                    "Smart Snap credit feature is currently disabled"
            );
        }
    }

    private static void validateIdempotencyKey(String key) {
        if (key == null || !UUID_V4.matcher(key).matches()) {
            throw new SmartSnapCreditException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must be a valid lowercase UUID v4"
            );
        }
    }

    private static void validateFingerprint(String fingerprint) {
        if (fingerprint == null || !SHA256_HEX.matcher(fingerprint).matches()) {
            throw new SmartSnapCreditException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REQUEST_FINGERPRINT",
                    "Request fingerprint must be a 64-character lowercase SHA-256 hex digest"
            );
        }
    }

    private void ensureEntitlementInitialized(long userId) {
        var existingGrant = repository.findLifetimeGrant(userId);
        if (existingGrant.isPresent()) {
            return;
        }
        try {
            long grantId = repository.insertLifetimeGrant(userId, "LAZY_EXPLICIT_INIT");
            repository.insertGrantLedgerEntry(userId, grantId);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            var concurrentGrant = repository.findLifetimeGrant(userId);
            if (concurrentGrant.isEmpty() || !repository.existsGrantLedgerEntry(userId, concurrentGrant.get().grantId())) {
                throw new SmartSnapCreditException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "CREDIT_LEDGER_INCONSISTENT",
                        "Entitlement grant conflict could not be reconciled"
                );
            }
        }
    }

    private static void validateBalanceInvariants(SmartSnapCreditRepository.BalanceSnapshot balance) {
        if (balance.remainingCredits() < 0
                || balance.lifetimeGranted() > SmartSnapCreditRepository.INITIAL_GRANT_CREDITS
                || balance.remainingCredits() > balance.lifetimeGranted()) {
            throw new SmartSnapCreditException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "CREDIT_LEDGER_INCONSISTENT",
                    "Credit ledger balance invariant violated"
            );
        }
    }
}
