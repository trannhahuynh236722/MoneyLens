package com.moneylens.backend.budget.dto;

import java.time.Instant;

public record MonthlyBudgetResponse(
        long budgetId,
        String month,
        String scope,
        Long categoryId,
        String categoryName,
        String categoryType,
        Boolean categorySystem,
        Boolean categoryActive,
        Boolean categoryArchived,
        long limitAmount,
        String note,
        Instant createdAt,
        Instant updatedAt
) {}
