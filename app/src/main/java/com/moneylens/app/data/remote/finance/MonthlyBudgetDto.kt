package com.moneylens.app.data.remote.finance

import java.math.BigDecimal

/**
 * Wire DTO matching Backend MonthlyBudgetResponse.
 * Monetary values use BigDecimal on the wire so Gson never truncates or coerces fractional/overflowing JSON numbers.
 */
data class MonthlyBudgetDto(
    val budgetId: Long? = null,
    val month: String? = null,
    val scope: String? = null,
    val categoryId: Long? = null,
    val categoryName: String? = null,
    val categoryType: String? = null,
    val categorySystem: Boolean? = null,
    val categoryActive: Boolean? = null,
    val categoryArchived: Boolean? = null,
    val limitAmount: BigDecimal? = null,
    val note: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null
)

/**
 * Wire DTO matching Backend MonthlyBudgetSummaryResponse.
 */
data class MonthlyBudgetSummaryDto(
    val month: String? = null,
    val periodStart: String? = null,
    val periodEndExclusive: String? = null,
    val overallSpendingStatus: String? = null,
    val overallSpendingMessage: String? = null,
    val totalExpense: BigDecimal? = null,
    val uncategorizedExpense: BigDecimal? = null,
    val expenseTransactionCount: Long? = null,
    val overallBudget: OverallBudgetSummaryDto? = null,
    val categoryBudgets: List<CategoryBudgetSummaryDto>? = null
)

/**
 * Wire DTO matching Backend OverallBudgetSummaryResponse.
 */
data class OverallBudgetSummaryDto(
    val budgetId: Long? = null,
    val month: String? = null,
    val limitAmount: BigDecimal? = null,
    val note: String? = null,
    val spentAmount: BigDecimal? = null,
    val remainingAmount: BigDecimal? = null,
    val overspentAmount: BigDecimal? = null,
    val usagePercent: BigDecimal? = null,
    val exactUsagePercent: BigDecimal? = null,
    val nearLimit: Boolean? = null,
    val overspent: Boolean? = null,
    val calculationStatus: String? = null,
    val calculationMessage: String? = null
)

/**
 * Wire DTO matching Backend CategoryBudgetSummaryResponse.
 */
data class CategoryBudgetSummaryDto(
    val budgetId: Long? = null,
    val month: String? = null,
    val categoryId: Long? = null,
    val categoryName: String? = null,
    val categoryType: String? = null,
    val categorySystem: Boolean? = null,
    val categoryActive: Boolean? = null,
    val categoryArchived: Boolean? = null,
    val limitAmount: BigDecimal? = null,
    val note: String? = null,
    val spentAmount: BigDecimal? = null,
    val remainingAmount: BigDecimal? = null,
    val overspentAmount: BigDecimal? = null,
    val usagePercent: BigDecimal? = null,
    val exactUsagePercent: BigDecimal? = null,
    val nearLimit: Boolean? = null,
    val overspent: Boolean? = null,
    val expenseTransactionCount: Long? = null,
    val calculationStatus: String? = null,
    val calculationMessage: String? = null
)

/**
 * Wire DTO matching Backend CreateMonthlyBudgetRequest.
 * Contains strictly the 4 contract fields because Backend uses @JsonAnySetter to reject unknown fields.
 */
data class CreateMonthlyBudgetDto(
    val month: String,
    val categoryId: Long? = null,
    val limitAmount: Long,
    val note: String? = null
)

/**
 * Wire DTO matching Backend UpdateMonthlyBudgetRequest.
 * Contains strictly limitAmount and note because Backend PUT does not change month or category scope.
 */
data class UpdateMonthlyBudgetDto(
    val limitAmount: Long,
    val note: String? = null
)
