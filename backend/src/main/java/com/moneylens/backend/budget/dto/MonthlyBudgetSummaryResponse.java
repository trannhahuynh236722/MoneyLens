package com.moneylens.backend.budget.dto;

import java.time.LocalDate;
import java.util.List;

public record MonthlyBudgetSummaryResponse(
        String month,
        LocalDate periodStart,
        LocalDate periodEndExclusive,
        BudgetCalculationStatus overallSpendingStatus,
        String overallSpendingMessage,
        Long totalExpense,
        Long uncategorizedExpense,
        long expenseTransactionCount,
        OverallBudgetSummaryResponse overallBudget,
        List<CategoryBudgetSummaryResponse> categoryBudgets
) {}
