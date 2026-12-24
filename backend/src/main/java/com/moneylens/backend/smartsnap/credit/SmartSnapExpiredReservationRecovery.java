package com.moneylens.backend.smartsnap.credit;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Bounded, restart-safe recovery worker for expired RESERVED analysis requests.
 * Each candidate is recovered in its own short REQUIRES_NEW transaction following the
 * consistent locking order: users(user_id) -> smart_snap_analysis_requests -> smart_snap_credit_ledger.
 */
@Component
public class SmartSnapExpiredReservationRecovery {

    private final SmartSnapCreditRepository repository;
    private final SmartSnapCreditProperties properties;
    private final TransactionTemplate requiresNewTx;

    public SmartSnapExpiredReservationRecovery(
            SmartSnapCreditRepository repository,
            SmartSnapCreditProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this.repository = repository;
        this.properties = properties;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public int recoverExpiredReservations() {
        if (!properties.enabled()) {
            return 0;
        }
        var candidates = repository.findExpiredReservationCandidates(properties.recoveryBatchSize());
        int recovered = 0;
        for (var candidate : candidates) {
            Boolean released = requiresNewTx.execute(status -> recoverSingle(candidate.userId(), candidate.requestId()));
            if (Boolean.TRUE.equals(released)) {
                recovered++;
            }
        }
        return recovered;
    }

    private boolean recoverSingle(long userId, long requestId) {
        if (repository.lockUserForUpdate(userId).isEmpty()) {
            return false;
        }
        int updated = repository.transitionExpiredReservation(requestId, userId, "LEASE_EXPIRED");
        if (updated == 1) {
            repository.insertReleaseLedgerEntry(userId, requestId);
            return true;
        }
        return false;
    }
}
