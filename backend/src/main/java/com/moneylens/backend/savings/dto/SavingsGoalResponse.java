package com.moneylens.backend.savings.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record SavingsGoalResponse(
        long goalId,
        String clientUuid,
        String name,
        long targetAmount,
        long initialAmount,
        Long contributionsAmount,
        Long totalSaved,
        Long remainingAmount,
        BigDecimal progress,
        BigDecimal progressRatio,
        SavingsGoalStatus status,
        LocalDate targetDate,
        String iconKey,
        int color,
        String colorHex,
        String note,
        boolean active,
        boolean archived,
        Instant createdAt,
        Instant updatedAt,
        SavingsGoalCalculationStatus calculationStatus,
        String calculationMessage
) {}
