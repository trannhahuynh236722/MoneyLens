package com.moneylens.backend.smartsnap.credit.dto;

import com.moneylens.backend.smartsnap.credit.SmartSnapRequestStatus;

public record CreditSettlementResult(
        boolean settledByThisCall,
        long requestId,
        SmartSnapRequestStatus authoritativeStatus,
        String recordedFailureCode,
        int remainingCredits
) {}
