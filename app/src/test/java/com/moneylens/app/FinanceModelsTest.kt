package com.moneylens.app

import com.moneylens.app.data.*
import com.moneylens.app.ui.screens.transaction.*
import org.junit.Assert.*
import org.junit.Test

class FinanceModelsTest {
    private val expense = TransactionUi(1, "Existing", "Ăn uống", 100, TransactionTypeUi.EXPENSE, "06/11/2026", "12:00", iconKey = "restaurant")

    @Test fun legacyTransactionsRemainUnassignedAndMissingCategoriesArePreserved() {
        val state = FinanceState(wallets = listOf(FinanceWallet("cash", "Tiền mặt", WalletKind.CASH, 500)))
        assertEquals(500L, state.walletBalance("cash", listOf(expense)))
        val legacy = expense.copy(category = "Danh mục cũ")
        val category = state.allCategories(listOf(legacy)).single { it.name == "Danh mục cũ" }
        assertEquals(category.id, state.allCategories(listOf(legacy)).single { it.name == "Danh mục cũ" }.id)
        assertEquals("Danh mục cũ", legacy.category)
    }

    @Test fun transferConservesTotalAndDeleteEditUseCurrentTransactionSnapshot() {
        val state = FinanceState(
            wallets = listOf(FinanceWallet("a", "A", WalletKind.CASH, 1000), FinanceWallet("b", "B", WalletKind.BANK, 500)),
            assignments = mapOf(1L to "a"),
            transfers = listOf(WalletTransfer("t", "a", "b", 200, "2026-11-06"))
        )
        assertEquals(700L, state.walletBalance("a", listOf(expense)))
        assertEquals(700L, state.walletBalance("b", listOf(expense)))
        assertEquals(1400L, state.wallets.sumOf { state.walletBalance(it.id, listOf(expense)) })
        assertEquals(500L, state.walletBalance("a", listOf(expense.copy(amount = 300))))
        assertEquals(800L, state.walletBalance("a", emptyList()))
        assertEquals(100L, summarizeSpending(listOf(expense), reportingRange(java.time.LocalDate.of(2026,11,6), ReportingPeriod.MONTH)).expense)
    }

    @Test fun monthlyBudgetsNeverLeakAcrossMonthAndCategoryLimitsAreSeparate() {
        val state = FinanceState(budgets = listOf(MonthlyBudget("2026-11", null, 1000), MonthlyBudget("2026-11", "food", 200)))
        assertEquals(1000L, state.overallBudget(java.time.YearMonth.of(2026,11))!!.limit)
        assertNull(state.overallBudget(java.time.YearMonth.of(2026,12)))
    }

    @Test fun savingsGoalProgressStatusAndRemainingCalculations() {
        val goal = SavingsGoal("g1", "Mua Macbook", 30_000_000L, 5_000_000L, "2026-12-31")
        val contributions = listOf(
            GoalContribution("c1", "g1", 10_000_000L, "2026-11-01"),
            GoalContribution("c2", "g1", 5_000_000L, "2026-11-05")
        )
        assertEquals(20_000_000L, goal.totalSaved(contributions))
        assertEquals(10_000_000L, goal.remainingAmount(contributions))
        assertEquals(0.6666667f, goal.progressPercentage(contributions), 0.001f)
        assertEquals(GoalStatus.IN_PROGRESS, goal.status(contributions))

        val finalContribution = GoalContribution("c3", "g1", 10_000_000L, "2026-11-10")
        val completedList = contributions + finalContribution
        assertEquals(30_000_000L, goal.totalSaved(completedList))
        assertEquals(0L, goal.remainingAmount(completedList))
        assertEquals(1.0f, goal.progressPercentage(completedList), 0.001f)
        assertEquals(GoalStatus.COMPLETED, goal.status(completedList))
    }
}
