package com.moneylens.app.data

import com.moneylens.app.ui.screens.savings.SavingsOverviewSummary
import com.moneylens.app.ui.screens.savings.buildSavingsGoalOverview
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.sortTransactionsNewestFirst
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth

data class BudgetEvaluation(
    val limit: Long,
    val spent: Long?,
    val remaining: Long?,
    val overspentAmount: Long?,
    val progressFraction: Float,
    val usagePercent: Int,
    val isNearLimit: Boolean,
    val isOverspent: Boolean,
    val isAvailable: Boolean
)

fun evaluateBudget(
    limit: Long,
    spent: Long?,
    hasOverflow: Boolean = false
): BudgetEvaluation {
    if (limit <= 0L || spent == null || hasOverflow || spent < 0L) {
        return BudgetEvaluation(
            limit = limit,
            spent = null,
            remaining = null,
            overspentAmount = null,
            progressFraction = 0f,
            usagePercent = 0,
            isNearLimit = false,
            isOverspent = false,
            isAvailable = false
        )
    }

    val limitBd = BigDecimal.valueOf(limit)
    val spentBd = BigDecimal.valueOf(spent)
    val fraction = spentBd.divide(limitBd, 6, RoundingMode.HALF_UP)
        .toFloat()
        .coerceIn(0f, 1f)
    val rawPercent = spentBd.multiply(BigDecimal.valueOf(100))
        .divide(limitBd, 0, RoundingMode.DOWN)
    val usagePercent = if (rawPercent > BigDecimal.valueOf(Int.MAX_VALUE.toLong())) {
        Int.MAX_VALUE
    } else {
        rawPercent.toInt()
    }
    val nearLimit = spentBd.multiply(BigDecimal.TEN) >= limitBd.multiply(BigDecimal.valueOf(8))
    val overspent = spent > limit
    val remaining = safeSubtractLong(limit, spent)
    val overspentAmount = if (overspent) safeSubtractLong(spent, limit) else 0L

    return BudgetEvaluation(
        limit = limit,
        spent = spent,
        remaining = remaining,
        overspentAmount = overspentAmount,
        progressFraction = fraction,
        usagePercent = usagePercent,
        isNearLimit = nearLimit,
        isOverspent = overspent,
        isAvailable = true
    )
}

data class WalletSummarySnapshot(
    val totalBalance: Long?,
    val perWalletBalances: Map<String, Long?>,
    val unassignedTransactionCount: Int,
    val hasOverflow: Boolean,
    val isAvailable: Boolean
)

fun buildWalletSummarySnapshot(
    financeState: FinanceState,
    transactions: List<TransactionUi>,
    transactionsReady: Boolean,
    includeArchivedInTotal: Boolean = true
): WalletSummarySnapshot {
    if (!transactionsReady) {
        return WalletSummarySnapshot(
            totalBalance = null,
            perWalletBalances = financeState.wallets.associate { it.id to null },
            unassignedTransactionCount = 0,
            hasOverflow = false,
            isAvailable = false
        )
    }

    val perWallet = linkedMapOf<String, Long?>()
    var anyOverflow = false
    for (wallet in financeState.wallets) {
        val balance = financeState.safeWalletBalance(wallet.id, transactions)
        if (balance == null) anyOverflow = true
        perWallet[wallet.id] = balance
    }
    val totalBalance = financeState.safeTotalWalletBalance(transactions, includeArchived = includeArchivedInTotal)
    if (totalBalance == null && financeState.wallets.any { includeArchivedInTotal || !it.archived }) {
        anyOverflow = true
    }

    val unassignedCount = transactions.count { financeState.assignments[it.id] == null }
    return WalletSummarySnapshot(
        totalBalance = totalBalance,
        perWalletBalances = perWallet,
        unassignedTransactionCount = unassignedCount,
        hasOverflow = anyOverflow,
        isAvailable = !anyOverflow
    )
}

data class DashboardFinanceSnapshot(
    val monthSummary: SpendingSummary,
    val weekSummary: SpendingSummary,
    val netCashFlowThisMonth: Long?,
    val overallBudget: MonthlyBudget?,
    val overallBudgetEvaluation: BudgetEvaluation?,
    val recentTransactions: List<TransactionUi>,
    val walletSummary: WalletSummarySnapshot,
    val savingsOverview: SavingsOverviewSummary,
    val transactionsReady: Boolean,
    val financeReady: Boolean
)

fun buildDashboardFinanceSnapshot(
    transactions: List<TransactionUi>,
    transactionsLoading: Boolean,
    transactionsError: String?,
    financeState: FinanceState,
    financeLoading: Boolean,
    financeError: String?,
    referenceDate: LocalDate = LocalDate.now()
): DashboardFinanceSnapshot {
    val transactionsReady = !transactionsLoading && transactionsError == null
    val financeReady = !financeLoading && financeError == null

    val monthSummary = if (transactionsReady) {
        summarizeSpending(transactions, reportingRange(referenceDate, ReportingPeriod.MONTH))
    } else {
        SpendingSummary(0L, 0L, emptyMap(), emptyMap(), 0, hasOverflow = false)
    }

    val monday = referenceDate.minusDays((referenceDate.dayOfWeek.value - 1).toLong())
    val weekSummary = if (transactionsReady) {
        summarizeSpending(transactions, DateRange(monday, monday.plusDays(7)))
    } else {
        SpendingSummary(0L, 0L, emptyMap(), emptyMap(), 0, hasOverflow = false)
    }

    val overallBudget = if (financeReady) {
        financeState.overallBudget(YearMonth.from(referenceDate))
    } else {
        null
    }

    val budgetEvaluation = overallBudget?.let { budget ->
        if (transactionsReady && !monthSummary.hasOverflow) {
            evaluateBudget(budget.limit, monthSummary.expense, hasOverflow = false)
        } else {
            evaluateBudget(budget.limit, spent = null, hasOverflow = monthSummary.hasOverflow)
        }
    }

    val recent = if (transactionsReady) {
        sortTransactionsNewestFirst(transactions).take(2)
    } else {
        emptyList()
    }

    val walletSummary = buildWalletSummarySnapshot(
        financeState = financeState,
        transactions = transactions,
        transactionsReady = transactionsReady
    )

    val savingsOverview = buildSavingsGoalOverview(
        goals = financeState.savingsGoals,
        contributions = financeState.savingsContributions
    )

    return DashboardFinanceSnapshot(
        monthSummary = monthSummary,
        weekSummary = weekSummary,
        netCashFlowThisMonth = if (transactionsReady) monthSummary.netCashFlow else null,
        overallBudget = overallBudget,
        overallBudgetEvaluation = budgetEvaluation,
        recentTransactions = recent,
        walletSummary = walletSummary,
        savingsOverview = savingsOverview,
        transactionsReady = transactionsReady,
        financeReady = financeReady
    )
}
