package com.moneylens.backend.smartsnap.credit.dto;

import com.moneylens.backend.smartsnap.credit.SmartSnapRequestStatus;

public record CreditReservationResult(
        Outcome outcome,
        long requestId,
        String leaseToken,
        SmartSnapRequestStatus status,
        String replayedResultJson,
        String recordedFailureCode,
        int remainingCredits
) {
    public enum Outcome {
        RESERVED_NEW,
        REPLAYED_SUCCESS,
        REPLAYED_FAILURE
    }
}
