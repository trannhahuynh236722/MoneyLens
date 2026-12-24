package com.moneylens.backend.savings.dto;

import java.time.Instant;
import java.time.LocalDate;

public record SavingsContributionResponse(
        long contributionId,
        long goalId,
        long amount,
        LocalDate date,
        String note,
        String clientUuid,
        Long walletId,
        Instant createdAt,
        Instant updatedAt
) {}
