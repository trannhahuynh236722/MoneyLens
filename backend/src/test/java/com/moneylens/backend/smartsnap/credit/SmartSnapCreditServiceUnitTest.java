package com.moneylens.backend.smartsnap.credit;

import com.moneylens.backend.smartsnap.credit.SmartSnapCreditRepository.AnalysisRequestRecord;
import com.moneylens.backend.smartsnap.credit.SmartSnapCreditRepository.BalanceSnapshot;
import com.moneylens.backend.smartsnap.credit.SmartSnapCreditRepository.GrantRecord;
import com.moneylens.backend.smartsnap.credit.SmartSnapCreditRepository.UserAccountStatus;
import com.moneylens.backend.smartsnap.credit.dto.CreditReservationResult;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SmartSnapCreditServiceUnitTest {

    private static final String IDEM_KEY = "11111111-2222-4333-8444-555555555555";
    private static final String FP = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String FP_OTHER = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    private SmartSnapCreditRepository repository;
    private SmartSnapCreditProperties enabledProps;
    private SmartSnapCreditProperties disabledProps;
    private SmartSnapCreditService service;
    private SmartSnapEntitlementInitializer initializer;

    @BeforeEach
    void setUp() {
        repository = mock(SmartSnapCreditRepository.class);
        enabledProps = new SmartSnapCreditProperties(true, 60, 50, 50, 100, false);
        disabledProps = new SmartSnapCreditProperties(false, 60, 50, 50, 100, false);
        service = new SmartSnapCreditService(repository, enabledProps);
        initializer = new SmartSnapEntitlementInitializer(repository, enabledProps);
    }

    @Test
    void getCreditSummary_isReadOnlyAndDistinguishesUninitializedAccount() {
        when(repository.findUserStatusReadOnly(1L)).thenReturn(Optional.of(new UserAccountStatus(1L, "ACTIVE")));
        when(repository.findLifetimeGrant(1L)).thenReturn(Optional.empty());

        var summary = service.getCreditSummary(1L);

        assertFalse(summary.entitlementInitialized());
        assertTrue(summary.eligibleForInitialGrant());
        assertEquals(0, summary.lifetimeGranted());
        assertEquals(0, summary.remainingCredits());
        assertFalse(summary.deepAnalysisAvailable());
        verify(repository, never()).insertLifetimeGrant(anyLong(), anyString());
        verify(repository, never()).insertGrantLedgerEntry(anyLong(), anyLong());
        verify(repository, never()).lockUserForUpdate(anyLong());
    }

    @Test
    void whenFeatureDisabled_endpointsRejectWithoutTouchingDatabase() {
        var disabledService = new SmartSnapCreditService(repository, disabledProps);
        var disabledInit = new SmartSnapEntitlementInitializer(repository, disabledProps);

        var ex1 = assertThrows(SmartSnapCreditException.class, () -> disabledService.getCreditSummary(1L));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex1.status());
        assertEquals("SMART_SNAP_DISABLED", ex1.errorCode());

        var ex2 = assertThrows(SmartSnapCreditException.class, () -> disabledInit.initializeForUser(1L));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex2.status());
        assertEquals("SMART_SNAP_DISABLED", ex2.errorCode());

        verifyNoInteractions(repository);
    }

    @Test
    void initializeForUser_grantsTenOnceAndRejectsIneligibleAccount() {
        when(repository.lockUserForUpdate(2L)).thenReturn(Optional.of(new UserAccountStatus(2L, "LOCKED")));
        var ex = assertThrows(SmartSnapCreditException.class, () -> initializer.initializeForUser(2L));
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("ACCOUNT_INELIGIBLE", ex.errorCode());

        when(repository.lockUserForUpdate(1L)).thenReturn(Optional.of(new UserAccountStatus(1L, "ACTIVE")));
        when(repository.findLifetimeGrant(1L)).thenReturn(Optional.empty());
        when(repository.insertLifetimeGrant(1L, "LAZY_EXPLICIT_INIT")).thenReturn(99L);
        when(repository.readBalanceSnapshot(1L)).thenReturn(new BalanceSnapshot(10, 10, 0, 0));

        var summary = initializer.initializeForUser(1L);
        assertTrue(summary.entitlementInitialized());
        assertFalse(summary.eligibleForInitialGrant());
        assertEquals(10, summary.lifetimeGranted());
        assertEquals(10, summary.remainingCredits());
        assertFalse(summary.deepAnalysisAvailable()); // geminiConfigured = false in SS-01
        verify(repository).insertGrantLedgerEntry(1L, 99L);
    }

    @Test
    void initializeForUser_whenGrantExistsWithoutLedger_failsSafelyWithoutDuplicateGrant() {
        when(repository.lockUserForUpdate(1L)).thenReturn(Optional.of(new UserAccountStatus(1L, "ACTIVE")));
        when(repository.findLifetimeGrant(1L)).thenReturn(Optional.of(new GrantRecord(5L, 1L, "LIFETIME_FREE_10", 10)));
        when(repository.existsGrantLedgerEntry(1L, 5L)).thenReturn(false);

        var ex = assertThrows(SmartSnapCreditException.class, () -> initializer.initializeForUser(1L));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, ex.status());
        assertEquals("CREDIT_LEDGER_INCONSISTENT", ex.errorCode());
        verify(repository, never()).insertLifetimeGrant(anyLong(), anyString());
    }

    @Test
    void reserveCredit_whenBalanceZero_returns403CreditsExhausted() {
        when(repository.lockUserForUpdate(1L)).thenReturn(Optional.of(new UserAccountStatus(1L, "ACTIVE")));
        when(repository.findRequestByUserAndIdempotencyKeyForUpdate(1L, IDEM_KEY)).thenReturn(Optional.empty());
        when(repository.findLifetimeGrant(1L)).thenReturn(Optional.of(new GrantRecord(5L, 1L, "LIFETIME_FREE_10", 10)));
        when(repository.readBalanceSnapshot(1L)).thenReturn(new BalanceSnapshot(10, 0, 0, 10));

        var ex = assertThrows(SmartSnapCreditException.class,
                () -> service.reserveCredit(1L, IDEM_KEY, FP, SmartSnapAnalysisMode.DEEP_OBJECT));
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("CREDITS_EXHAUSTED", ex.errorCode());
    }

    @Test
    void reserveCredit_idempotencyReplaySuccessFailureMismatchAndPurged() {
        when(repository.lockUserForUpdate(1L)).thenReturn(Optional.of(new UserAccountStatus(1L, "ACTIVE")));
        when(repository.readBalanceSnapshot(1L)).thenReturn(new BalanceSnapshot(10, 9, 0, 1));

        // 1. Payload mismatch -> 409
        when(repository.findRequestByUserAndIdempotencyKeyForUpdate(1L, IDEM_KEY))
                .thenReturn(Optional.of(new AnalysisRequestRecord(
                        10L, 1L, IDEM_KEY, FP_OTHER, SmartSnapAnalysisMode.DEEP_OBJECT,
                        SmartSnapRequestStatus.SUCCEEDED, UUID.randomUUID().toString(), false, "{\"ok\":true}", false, null)));
        var mismatch = assertThrows(SmartSnapCreditException.class,
                () -> service.reserveCredit(1L, IDEM_KEY, FP, SmartSnapAnalysisMode.DEEP_OBJECT));
        assertEquals(HttpStatus.CONFLICT, mismatch.status());
        assertEquals("IDEMPOTENCY_PAYLOAD_MISMATCH", mismatch.errorCode());

        // 2. Purged succeeded result -> 410 RESULT_EXPIRED
        when(repository.findRequestByUserAndIdempotencyKeyForUpdate(1L, IDEM_KEY))
                .thenReturn(Optional.of(new AnalysisRequestRecord(
                        10L, 1L, IDEM_KEY, FP, SmartSnapAnalysisMode.DEEP_OBJECT,
                        SmartSnapRequestStatus.SUCCEEDED, UUID.randomUUID().toString(), false, null, true, null)));
        var purged = assertThrows(SmartSnapCreditException.class,
                () -> service.reserveCredit(1L, IDEM_KEY, FP, SmartSnapAnalysisMode.DEEP_OBJECT));
        assertEquals(HttpStatus.GONE, purged.status());
        assertEquals("RESULT_EXPIRED", purged.errorCode());

        // 3. Replayed success -> no new reserve
        when(repository.findRequestByUserAndIdempotencyKeyForUpdate(1L, IDEM_KEY))
                .thenReturn(Optional.of(new AnalysisRequestRecord(
                        10L, 1L, IDEM_KEY, FP, SmartSnapAnalysisMode.DEEP_OBJECT,
                        SmartSnapRequestStatus.SUCCEEDED, UUID.randomUUID().toString(), false, "{\"ok\":true}", false, null)));
        var replayOk = service.reserveCredit(1L, IDEM_KEY, FP, SmartSnapAnalysisMode.DEEP_OBJECT);
        assertEquals(CreditReservationResult.Outcome.REPLAYED_SUCCESS, replayOk.outcome());
        assertEquals("{\"ok\":true}", replayOk.replayedResultJson());
        verify(repository, never()).insertReserveLedgerEntry(anyLong(), anyLong());

        // 4. Replayed failure -> no redispatch
        when(repository.findRequestByUserAndIdempotencyKeyForUpdate(1L, IDEM_KEY))
                .thenReturn(Optional.of(new AnalysisRequestRecord(
                        11L, 1L, IDEM_KEY, FP, SmartSnapAnalysisMode.DEEP_OBJECT,
                        SmartSnapRequestStatus.FAILED, UUID.randomUUID().toString(), false, null, false, "QUOTA_429")));
        var replayFail = service.reserveCredit(1L, IDEM_KEY, FP, SmartSnapAnalysisMode.DEEP_OBJECT);
        assertEquals(CreditReservationResult.Outcome.REPLAYED_FAILURE, replayFail.outcome());
        assertEquals(SmartSnapRequestStatus.FAILED, replayFail.status());
        assertEquals("QUOTA_429", replayFail.recordedFailureCode());
    }

    @Test
    void settleSuccess_whenLeaseExpiredBeforeRecovery_expiresAndReleasesInsteadOfCommitting() {
        String lease = UUID.randomUUID().toString();
        when(repository.lockUserForUpdate(1L)).thenReturn(Optional.of(new UserAccountStatus(1L, "ACTIVE")));
        when(repository.findRequestByIdAndUserForUpdate(20L, 1L))
                .thenReturn(Optional.of(new AnalysisRequestRecord(
                        20L, 1L, IDEM_KEY, FP, SmartSnapAnalysisMode.DEEP_OBJECT,
                        SmartSnapRequestStatus.RESERVED, lease, true, null, false, null)));
        when(repository.transitionReservedToSucceededIfLeaseValid(20L, 1L, lease, "gemini-flash", "{\"ok\":true}"))
                .thenReturn(0);
        when(repository.transitionExpiredReservation(20L, 1L, "LEASE_EXPIRED_LATE_RESPONSE"))
                .thenReturn(1);
        when(repository.readBalanceSnapshot(1L)).thenReturn(new BalanceSnapshot(10, 10, 0, 0));

        var result = service.settleSuccess(1L, 20L, lease, "gemini-flash", "{\"ok\":true}");

        assertFalse(result.settledByThisCall());
        assertEquals(SmartSnapRequestStatus.EXPIRED, result.authoritativeStatus());
        assertEquals(10, result.remainingCredits());
        verify(repository, never()).insertCommitLedgerEntry(anyLong(), anyLong());
        verify(repository).insertReleaseLedgerEntry(1L, 20L);
    }

    @Test
    void settleUnknownOutcome_releasesUserCreditAndDuplicateSettlementIsHarmless() {
        String lease = UUID.randomUUID().toString();
        when(repository.lockUserForUpdate(1L)).thenReturn(Optional.of(new UserAccountStatus(1L, "ACTIVE")));
        when(repository.findRequestByIdAndUserForUpdate(21L, 1L))
                .thenReturn(Optional.of(new AnalysisRequestRecord(
                        21L, 1L, IDEM_KEY, FP, SmartSnapAnalysisMode.DEEP_OBJECT,
                        SmartSnapRequestStatus.RESERVED, lease, false, null, false, null)))
                .thenReturn(Optional.of(new AnalysisRequestRecord(
                        21L, 1L, IDEM_KEY, FP, SmartSnapAnalysisMode.DEEP_OBJECT,
                        SmartSnapRequestStatus.UNKNOWN_OUTCOME, lease, false, null, false, "PROVIDER_TIMEOUT")));
        when(repository.transitionReservedToFailureOrUnknown(
                21L, 1L, lease, SmartSnapRequestStatus.UNKNOWN_OUTCOME, "PROVIDER_TIMEOUT"))
                .thenReturn(1);
        when(repository.readBalanceSnapshot(1L)).thenReturn(new BalanceSnapshot(10, 10, 0, 0));

        var first = service.settleUnknownOutcome(1L, 21L, lease, "PROVIDER_TIMEOUT");
        assertTrue(first.settledByThisCall());
        assertEquals(SmartSnapRequestStatus.UNKNOWN_OUTCOME, first.authoritativeStatus());
        verify(repository, times(1)).insertReleaseLedgerEntry(1L, 21L);

        var duplicate = service.settleUnknownOutcome(1L, 21L, lease, "PROVIDER_TIMEOUT");
        assertFalse(duplicate.settledByThisCall());
        assertEquals(SmartSnapRequestStatus.UNKNOWN_OUTCOME, duplicate.authoritativeStatus());
        verify(repository, times(1)).insertReleaseLedgerEntry(1L, 21L);
    }

    @Test
    void settleSuccess_handlesClockBoundaryExpiryAndRejectsMismatchedLeaseToken() {
        String lease = UUID.randomUUID().toString();
        String wrongLease = UUID.randomUUID().toString();
        when(repository.lockUserForUpdate(1L)).thenReturn(Optional.of(new UserAccountStatus(1L, "ACTIVE")));
        // Lease was not yet expired at SELECT time (false), then ticked past expiry at UPDATE time (0 rows).
        when(repository.findRequestByIdAndUserForUpdate(22L, 1L))
                .thenReturn(Optional.of(new AnalysisRequestRecord(
                        22L, 1L, IDEM_KEY, FP, SmartSnapAnalysisMode.DEEP_OBJECT,
                        SmartSnapRequestStatus.RESERVED, lease, false, null, false, null)));
        when(repository.transitionReservedToSucceededIfLeaseValid(22L, 1L, wrongLease, "gemini-flash", "{\"ok\":true}"))
                .thenReturn(0);
        when(repository.transitionReservedToSucceededIfLeaseValid(22L, 1L, lease, "gemini-flash", "{\"ok\":true}"))
                .thenReturn(0);
        when(repository.transitionExpiredReservation(22L, 1L, "LEASE_EXPIRED_LATE_RESPONSE"))
                .thenReturn(1);
        when(repository.readBalanceSnapshot(1L)).thenReturn(new BalanceSnapshot(10, 10, 0, 0));

        var badToken = assertThrows(SmartSnapCreditException.class,
                () -> service.settleSuccess(1L, 22L, wrongLease, "gemini-flash", "{\"ok\":true}"));
        assertEquals(HttpStatus.CONFLICT, badToken.status());
        assertEquals("INVALID_LEASE_TOKEN", badToken.errorCode());
        verify(repository, never()).insertReleaseLedgerEntry(anyLong(), anyLong());

        var boundaryExpired = service.settleSuccess(1L, 22L, lease, "gemini-flash", "{\"ok\":true}");
        assertFalse(boundaryExpired.settledByThisCall());
        assertEquals(SmartSnapRequestStatus.EXPIRED, boundaryExpired.authoritativeStatus());
        verify(repository).insertReleaseLedgerEntry(1L, 22L);
        verify(repository, never()).insertCommitLedgerEntry(anyLong(), anyLong());
    }
}
