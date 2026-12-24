package com.moneylens.backend.smartsnap.credit.dto;

public record CreditSummaryResponse(
        boolean entitlementInitialized,
        boolean eligibleForInitialGrant,
        int lifetimeGranted,
        int remainingCredits,
        int reservedCredits,
        int usedCredits,
        boolean deepAnalysisAvailable
) {}
