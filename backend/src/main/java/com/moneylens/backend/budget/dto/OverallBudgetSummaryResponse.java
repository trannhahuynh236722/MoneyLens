package com.moneylens.backend.budget.dto;

import java.math.BigDecimal;

public record OverallBudgetSummaryResponse(
        long budgetId,
        String month,
        long limitAmount,
        String note,
        Long spentAmount,
        Long remainingAmount,
        Long overspentAmount,
        Long usagePercent,
        BigDecimal exactUsagePercent,
        boolean nearLimit,
        boolean overspent,
        BudgetCalculationStatus calculationStatus,
        String calculationMessage
) {}
