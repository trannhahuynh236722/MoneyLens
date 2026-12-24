package com.moneylens.backend.smartsnap.credit;

import com.moneylens.backend.smartsnap.credit.dto.CreditSummaryResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Decoupled, idempotent one-time entitlement initializer.
 * Has zero dependency from AuthService or RegistrationOtpService.
 */
@Service
public class SmartSnapEntitlementInitializer {

    private final SmartSnapCreditRepository repository;
    private final SmartSnapCreditProperties properties;

    public SmartSnapEntitlementInitializer(
            SmartSnapCreditRepository repository,
            SmartSnapCreditProperties properties
    ) {
        this.repository = repository;
        this.properties = properties;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CreditSummaryResponse initializeForUser(long userId) {
        if (!properties.enabled()) {
            throw new SmartSnapCreditException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "SMART_SNAP_DISABLED",
                    "Smart Snap credit feature is currently disabled"
            );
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
                    "Account is not eligible for Smart Snap credits"
            );
        }

        var existingGrant = repository.findLifetimeGrant(userId);
        if (existingGrant.isPresent()) {
            verifyGrantLedgerConsistency(userId, existingGrant.get().grantId());
            return buildInitializedSummary(userId);
        }

        try {
            long grantId = repository.insertLifetimeGrant(userId, "LAZY_EXPLICIT_INIT");
            repository.insertGrantLedgerEntry(userId, grantId);
        } catch (DuplicateKeyException ex) {
            // Expected only if a concurrent transaction inserted the unique (user_id, grant_key) row.
            var concurrentGrant = repository.findLifetimeGrant(userId)
                    .orElseThrow(() -> new SmartSnapCreditException(
                            HttpStatus.INTERNAL_SERVER_ERROR,
                            "CREDIT_LEDGER_INCONSISTENT",
                            "Entitlement grant conflict could not be reconciled"
                    ));
            verifyGrantLedgerConsistency(userId, concurrentGrant.grantId());
        }

        return buildInitializedSummary(userId);
    }

    private void verifyGrantLedgerConsistency(long userId, long grantId) {
        if (!repository.existsGrantLedgerEntry(userId, grantId)) {
            throw new SmartSnapCreditException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "CREDIT_LEDGER_INCONSISTENT",
                    "Entitlement grant exists without matching GRANT ledger entry"
            );
        }
    }

    private CreditSummaryResponse buildInitializedSummary(long userId) {
        var balance = repository.readBalanceSnapshot(userId);
        if (balance.remainingCredits() < 0
                || balance.lifetimeGranted() != SmartSnapCreditRepository.INITIAL_GRANT_CREDITS
                || balance.remainingCredits() > balance.lifetimeGranted()) {
            throw new SmartSnapCreditException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "CREDIT_LEDGER_INCONSISTENT",
                    "Credit ledger balance invariant violated"
            );
        }
        boolean deepAvailable = properties.geminiConfigured() && balance.remainingCredits() > 0;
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
}
