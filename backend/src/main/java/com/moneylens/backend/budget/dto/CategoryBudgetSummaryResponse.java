package com.moneylens.backend.budget.dto;

import java.math.BigDecimal;

public record CategoryBudgetSummaryResponse(
        long budgetId,
        String month,
        long categoryId,
        String categoryName,
        String categoryType,
        boolean categorySystem,
        boolean categoryActive,
        boolean categoryArchived,
        long limitAmount,
        String note,
        Long spentAmount,
        Long remainingAmount,
        Long overspentAmount,
        Long usagePercent,
        BigDecimal exactUsagePercent,
        boolean nearLimit,
        boolean overspent,
        long expenseTransactionCount,
        BudgetCalculationStatus calculationStatus,
        String calculationMessage
) {}
