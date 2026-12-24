package com.moneylens.app

import com.moneylens.app.data.FinanceCategory
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.FinanceWallet
import com.moneylens.app.data.GoalContribution
import com.moneylens.app.data.MonthlyBudget
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.RemoteTransactionState
import com.moneylens.app.data.ReportingPeriod
import com.moneylens.app.data.SavingsGoal
import com.moneylens.app.data.WalletKind
import com.moneylens.app.data.WalletTransfer
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.buildDashboardFinanceSnapshot
import com.moneylens.app.data.buildWalletSummarySnapshot
import com.moneylens.app.data.evaluateBudget
import com.moneylens.app.data.overallBudget
import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import com.moneylens.app.data.reportingRange
import com.moneylens.app.data.safeSpendingTrend
import com.moneylens.app.data.safeTotalWalletBalance
import com.moneylens.app.data.safeWalletBalance
import com.moneylens.app.data.summarizeSpending
import com.moneylens.app.data.walletBalance
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.sortTransactionsNewestFirst
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.time.LocalDate
import java.time.YearMonth

class DashboardFinanceAccuracyTest {

    private fun tx(
        id: Long,
        amount: Long,
        type: TransactionTypeUi = TransactionTypeUi.EXPENSE,
        category: String = if (type == TransactionTypeUi.INCOME) "Thu nhập" else "Ăn uống",
        dateLabel: String = "15/11/2026",
        time: String = "09:00",
        title: String = "Giao dịch $id"
    ) = TransactionUi(
        id = id,
        title = title,
        category = category,
        amount = amount,
        type = type,
        dateLabel = dateLabel,
        time = time,
        iconKey = if (type == TransactionTypeUi.INCOME) "wallet" else "restaurant"
    )

    @Test
    fun `1_incomeExpenseAndNetCashFlow calculateAccuratelyAndDifferFromWalletBalance`() {
        val transactions = listOf(
            tx(1, 10_000_000L, TransactionTypeUi.INCOME, dateLabel = "05/11/2026"),
            tx(2, 3_200_000L, TransactionTypeUi.EXPENSE, "Ăn uống", "10/11/2026"),
            tx(3, 8_500_000L, TransactionTypeUi.EXPENSE, "Nhà ở", "12/11/2026")
        )
        val finance = FinanceState(
            wallets = listOf(FinanceWallet("w1", "Ví chính", WalletKind.CASH, 20_000_000L)),
            assignments = mapOf(1L to "w1", 2L to "w1", 3L to "w1")
        )
        val snapshot = buildDashboardFinanceSnapshot(
            transactions = transactions,
            transactionsLoading = false,
            transactionsError = null,
            financeState = finance,
            financeLoading = false,
            financeError = null,
            referenceDate = LocalDate.of(2026, 11, 20)
        )

        assertEquals(10_000_000L, snapshot.monthSummary.income)
        assertEquals(11_700_000L, snapshot.monthSummary.expense)
        assertEquals(-1_700_000L, snapshot.netCashFlowThisMonth)
        assertEquals(18_300_000L, snapshot.walletSummary.totalBalance)
        assertTrue(snapshot.netCashFlowThisMonth != snapshot.walletSummary.totalBalance)
    }

    @Test
    fun `2_walletOpeningBalances arePreservedWithZeroTransactions`() {
        val finance = FinanceState(
            wallets = listOf(
                FinanceWallet("w1", "Tiền mặt", WalletKind.CASH, 1_500_000L),
                FinanceWallet("w2", "Ngân hàng", WalletKind.BANK, 8_500_000L)
            )
        )
        val walletSummary = buildWalletSummarySnapshot(finance, emptyList(), transactionsReady = true)

        assertEquals(1_500_000L, walletSummary.perWalletBalances["w1"])
        assertEquals(8_500_000L, walletSummary.perWalletBalances["w2"])
        assertEquals(10_000_000L, walletSummary.totalBalance)
        assertTrue(walletSummary.isAvailable)
    }

    @Test
    fun `3_assignedTransactions adjustOnlyTargetWalletBalances`() {
        val transactions = listOf(
            tx(1, 5_000_000L, TransactionTypeUi.INCOME),
            tx(2, 1_200_000L, TransactionTypeUi.EXPENSE),
            tx(3, 300_000L, TransactionTypeUi.EXPENSE)
        )
        val finance = FinanceState(
            wallets = listOf(
                FinanceWallet("w1", "Ví A", WalletKind.CASH, 1_000_000L),
                FinanceWallet("w2", "Ví B", WalletKind.BANK, 2_000_000L)
            ),
            assignments = mapOf(1L to "w1", 2L to "w1", 3L to "w2")
        )

        assertEquals(4_800_000L, finance.safeWalletBalance("w1", transactions))
        assertEquals(1_700_000L, finance.safeWalletBalance("w2", transactions))
        assertEquals(6_500_000L, finance.safeTotalWalletBalance(transactions))
    }

    @Test
    fun `4_walletTransfers conserveCombinedTotalAndDoNotAffectIncomeOrExpense`() {
        val transactions = listOf(
            tx(1, 2_000_000L, TransactionTypeUi.INCOME),
            tx(2, 500_000L, TransactionTypeUi.EXPENSE)
        )
        val finance = FinanceState(
            wallets = listOf(
                FinanceWallet("w1", "Tiền mặt", WalletKind.CASH, 3_000_000L),
                FinanceWallet("w2", "Ngân hàng", WalletKind.BANK, 1_000_000L)
            ),
            assignments = mapOf(1L to "w2", 2L to "w1"),
            transfers = listOf(
                WalletTransfer("t1", "w2", "w1", 750_000L, "2026-11-16")
            )
        )
        val snapshot = buildDashboardFinanceSnapshot(
            transactions, false, null, finance, false, null, LocalDate.of(2026, 11, 20)
        )

        assertEquals(3_250_000L, snapshot.walletSummary.perWalletBalances["w1"])
        assertEquals(2_250_000L, snapshot.walletSummary.perWalletBalances["w2"])
        assertEquals(5_500_000L, snapshot.walletSummary.totalBalance)
        assertEquals(2_000_000L, snapshot.monthSummary.income)
        assertEquals(500_000L, snapshot.monthSummary.expense)
        assertEquals(1_500_000L, snapshot.netCashFlowThisMonth)
    }

    @Test
    fun `5_unassignedTransactions doNotAffectWalletsButStillAppearInCashFlow`() {
        val transactions = listOf(
            tx(1, 1_000_000L, TransactionTypeUi.EXPENSE),
            tx(2, 4_000_000L, TransactionTypeUi.INCOME)
        )
        val finance = FinanceState(
            wallets = listOf(FinanceWallet("w1", "Tiền mặt", WalletKind.CASH, 2_500_000L)),
            assignments = emptyMap()
        )
        val snapshot = buildDashboardFinanceSnapshot(
            transactions, false, null, finance, false, null, LocalDate.of(2026, 11, 20)
        )

        assertEquals(2_500_000L, snapshot.walletSummary.perWalletBalances["w1"])
        assertEquals(2, snapshot.walletSummary.unassignedTransactionCount)
        assertEquals(4_000_000L, snapshot.monthSummary.income)
        assertEquals(1_000_000L, snapshot.monthSummary.expense)
    }

    @Test
    fun `6_transactionCreateEditDelete recomputesTotalsBudgetAndWalletsImmediately`() {
        val finance = FinanceState(
            wallets = listOf(FinanceWallet("w1", "Ví chính", WalletKind.CASH, 5_000_000L)),
            budgets = listOf(MonthlyBudget("2026-11", null, 2_000_000L)),
            assignments = mapOf(1L to "w1", 2L to "w1")
        )
        val ref = LocalDate.of(2026, 11, 15)

        val afterCreate = listOf(
            tx(1, 600_000L, TransactionTypeUi.EXPENSE, "Ăn uống", "15/11/2026"),
            tx(2, 400_000L, TransactionTypeUi.EXPENSE, "Di chuyển", "15/11/2026")
        )
        val snap1 = buildDashboardFinanceSnapshot(afterCreate, false, null, finance, false, null, ref)
        assertEquals(1_000_000L, snap1.monthSummary.expense)
        assertEquals(50, snap1.overallBudgetEvaluation!!.usagePercent)
        assertEquals(4_000_000L, snap1.walletSummary.perWalletBalances["w1"])

        val afterEdit = afterCreate.map { if (it.id == 1L) it.copy(amount = 1_800_000L) else it }
        val snap2 = buildDashboardFinanceSnapshot(afterEdit, false, null, finance, false, null, ref)
        assertEquals(2_200_000L, snap2.monthSummary.expense)
        assertTrue(snap2.overallBudgetEvaluation!!.isOverspent)
        assertEquals(-200_000L, snap2.overallBudgetEvaluation.remaining)
        assertEquals(2_800_000L, snap2.walletSummary.perWalletBalances["w1"])

        val afterDelete = afterEdit.filterNot { it.id == 1L }
        val snap3 = buildDashboardFinanceSnapshot(afterDelete, false, null, finance, false, null, ref)
        assertEquals(400_000L, snap3.monthSummary.expense)
        assertFalse(snap3.overallBudgetEvaluation!!.isOverspent)
        assertEquals(4_600_000L, snap3.walletSummary.perWalletBalances["w1"])
    }

    @Test
    fun `7_monthlyAndWeeklyReporting handleCrossMonthAndCrossYearWeekCorrectly`() {
        // Reference date: Thursday 2026-12-31 -> Monday is 2026-12-28, Sunday is 2027-01-03
        val transactions = listOf(
            tx(1, 100_000L, dateLabel = "27/12/2026"), // Prior week, Dec 2026
            tx(2, 200_000L, dateLabel = "28/12/2026"), // Mon of week, Dec 2026
            tx(3, 300_000L, dateLabel = "31/12/2026"), // Thu of week, Dec 2026
            tx(4, 400_000L, dateLabel = "01/01/2027"), // Fri of week, Jan 2027
            tx(5, 500_000L, dateLabel = "03/01/2027"), // Sun of week, Jan 2027
            tx(6, 600_000L, dateLabel = "04/01/2027")  // Next week Mon, Jan 2027
        )
        val snap = buildDashboardFinanceSnapshot(
            transactions, false, null, FinanceState(), false, null, LocalDate.of(2026, 12, 31)
        )

        assertEquals(600_000L, snap.monthSummary.expense) // 100k + 200k + 300k in Dec 2026
        assertEquals(1_400_000L, snap.weekSummary.expense) // 200k + 300k + 400k + 500k in week
    }

    @Test
    fun `8_leapYearsAndYearBoundaries useStrictCalendarBoundaries`() {
        val transactions = listOf(
            tx(1, 100_000L, dateLabel = "29/02/2024"), // Valid leap day
            tx(2, 200_000L, dateLabel = "29/02/2025"), // Invalid non-leap day
            tx(3, 300_000L, dateLabel = "31/12/2024"),
            tx(4, 400_000L, dateLabel = "01/01/2025")
        )
        val feb2024 = summarizeSpending(transactions, reportingRange(LocalDate.of(2024, 2, 1), ReportingPeriod.MONTH))
        assertEquals(100_000L, feb2024.expense)
        assertEquals(1, feb2024.invalidDateCount)

        val year2024 = summarizeSpending(transactions, reportingRange(LocalDate.of(2024, 6, 1), ReportingPeriod.YEAR))
        assertEquals(400_000L, year2024.expense)

        val feb2025 = summarizeSpending(transactions, reportingRange(LocalDate.of(2025, 2, 1), ReportingPeriod.MONTH))
        assertEquals(0L, feb2025.expense)
        assertEquals(1, feb2025.invalidDateCount)
    }

    @Test
    fun `9_invalidLegacyDates areCountedAndNeverCrashOrCorruptTotals`() {
        val transactions = listOf(
            tx(1, 250_000L, dateLabel = "10/11/2026"),
            tx(2, 999_999L, dateLabel = "31/02/2026"),
            tx(3, 888_888L, dateLabel = "2026-11-10"),
            tx(4, 777_777L, dateLabel = "not-a-date"),
            tx(5, 666_666L, dateLabel = "")
        )
        val summary = summarizeSpending(transactions, reportingRange(LocalDate.of(2026, 11, 1), ReportingPeriod.MONTH))

        assertEquals(250_000L, summary.expense)
        assertEquals(0L, summary.income)
        assertEquals(4, summary.invalidDateCount)
        assertFalse(summary.hasOverflow)
    }

    @Test
    fun `10_categoryBreakdown aggregatesExpenseCategoriesSortedDescendingAndExcludesIncome`() {
        val transactions = listOf(
            tx(1, 5_000_000L, TransactionTypeUi.INCOME, "Thu nhập", "05/11/2026"),
            tx(2, 120_000L, TransactionTypeUi.EXPENSE, "Ăn uống", "06/11/2026"),
            tx(3, 80_000L, TransactionTypeUi.EXPENSE, "Ăn uống", "07/11/2026"),
            tx(4, 450_000L, TransactionTypeUi.EXPENSE, "Mua sắm", "08/11/2026"),
            tx(5, 90_000L, TransactionTypeUi.EXPENSE, "Danh mục cũ", "09/11/2026")
        )
        val summary = summarizeSpending(transactions, reportingRange(LocalDate.of(2026, 11, 1), ReportingPeriod.MONTH))

        assertEquals(listOf("Mua sắm" to 450_000L, "Ăn uống" to 200_000L, "Danh mục cũ" to 90_000L), summary.categories.toList())
        assertFalse(summary.categories.containsKey("Thu nhập"))
    }

    @Test
    fun `11_overallAndCategoryBudgets stayDistinctAndIsolatedByMonthWithExact80PercentAlert`() {
        val finance = FinanceState(
            categories = listOf(
                FinanceCategory("food", "Ăn uống", TransactionTypeUi.EXPENSE),
                FinanceCategory("transport", "Di chuyển", TransactionTypeUi.EXPENSE)
            ),
            budgets = listOf(
                MonthlyBudget("2026-11", null, 1_000_000L),
                MonthlyBudget("2026-11", "food", 500_000L),
                MonthlyBudget("2026-12", null, 2_000_000L)
            )
        )
        val transactions = listOf(
            tx(1, 400_000L, TransactionTypeUi.EXPENSE, "Ăn uống", "10/11/2026"),
            tx(2, 400_000L, TransactionTypeUi.EXPENSE, "Di chuyển", "12/11/2026"),
            tx(3, 5_000_000L, TransactionTypeUi.INCOME, "Thu nhập", "12/11/2026")
        )

        val novSummary = summarizeSpending(transactions, reportingRange(LocalDate.of(2026, 11, 1), ReportingPeriod.MONTH))
        val novOverall = finance.overallBudget(YearMonth.of(2026, 11))!!
        val overallEval = evaluateBudget(novOverall.limit, novSummary.expense)
        assertEquals(800_000L, overallEval.spent)
        assertEquals(200_000L, overallEval.remaining)
        assertEquals(80, overallEval.usagePercent)
        assertTrue(overallEval.isNearLimit)
        assertFalse(overallEval.isOverspent)

        val foodBudget = finance.budgets.single { it.month == "2026-11" && it.categoryId == "food" }
        val foodEval = evaluateBudget(foodBudget.limit, novSummary.categories["Ăn uống"] ?: 0L)
        assertEquals(400_000L, foodEval.spent)
        assertEquals(100_000L, foodEval.remaining)
        assertEquals(80, foodEval.usagePercent)
        assertTrue(foodEval.isNearLimit)

        // December budget must not leak into November, and November expenses must not leak into December
        val decSummary = summarizeSpending(transactions, reportingRange(LocalDate.of(2026, 12, 1), ReportingPeriod.MONTH))
        val decOverall = finance.overallBudget(YearMonth.of(2026, 12))!!
        val decEval = evaluateBudget(decOverall.limit, decSummary.expense)
        assertEquals(0L, decEval.spent)
        assertEquals(2_000_000L, decEval.remaining)
    }

    @Test
    fun `12_overspending clampsProgressBarAtOneAndReportsExactExcess`() {
        val eval = evaluateBudget(limit = 1_000_000L, spent = 1_450_000L)
        assertTrue(eval.isAvailable)
        assertTrue(eval.isOverspent)
        assertTrue(eval.isNearLimit)
        assertEquals(-450_000L, eval.remaining)
        assertEquals(450_000L, eval.overspentAmount)
        assertEquals(1.0f, eval.progressFraction, 0.0001f)
        assertEquals(145, eval.usagePercent)
    }

    @Test
    fun `13_missingBudget staysUnsetWithNullEvaluation`() {
        val snap = buildDashboardFinanceSnapshot(
            transactions = listOf(tx(1, 500_000L, dateLabel = "15/11/2026")),
            transactionsLoading = false,
            transactionsError = null,
            financeState = FinanceState(budgets = listOf(MonthlyBudget("2026-10", null, 3_000_000L))),
            financeLoading = false,
            financeError = null,
            referenceDate = LocalDate.of(2026, 11, 15)
        )
        assertNull(snap.overallBudget)
        assertNull(snap.overallBudgetEvaluation)
    }

    @Test
    fun `14_savingsGoalProgress usesInitialPlusContributionsWithoutAffectingIncomeExpenseOrWallets`() {
        val goal = SavingsGoal("g1", "Mua laptop", 20_000_000L, 4_000_000L, "2027-05-01")
        val contributions = listOf(
            GoalContribution("c1", "g1", 3_000_000L, "2026-11-05"),
            GoalContribution("c2", "g1", 3_000_000L, "2026-11-15")
        )
        val finance = FinanceState(
            wallets = listOf(FinanceWallet("w1", "Ví chính", WalletKind.CASH, 10_000_000L)),
            savingsGoals = listOf(goal),
            savingsContributions = contributions
        )
        val snap = buildDashboardFinanceSnapshot(
            transactions = emptyList(),
            transactionsLoading = false,
            transactionsError = null,
            financeState = finance,
            financeLoading = false,
            financeError = null,
            referenceDate = LocalDate.of(2026, 11, 20)
        )

        assertEquals(10_000_000L, snap.savingsOverview.totalSaved)
        assertEquals(20_000_000L, snap.savingsOverview.totalTarget)
        assertEquals(0.5f, snap.savingsOverview.overallProgress, 0.0001f)
        assertEquals(0L, snap.monthSummary.income)
        assertEquals(0L, snap.monthSummary.expense)
        assertEquals(10_000_000L, snap.walletSummary.totalBalance)
    }

    @Test
    fun `15_archivedSavingsGoals areExcludedFromOverviewTotals`() {
        val active = SavingsGoal("g1", "Đang chạy", 10_000_000L, 2_000_000L, "2027-01-01", archived = false)
        val archived = SavingsGoal("g2", "Đã lưu trữ", 50_000_000L, 30_000_000L, "2027-01-01", archived = true)
        val contributions = listOf(
            GoalContribution("c1", "g1", 1_000_000L, "2026-11-01"),
            GoalContribution("c2", "g2", 5_000_000L, "2026-11-02")
        )
        val snap = buildDashboardFinanceSnapshot(
            transactions = emptyList(),
            transactionsLoading = false,
            transactionsError = null,
            financeState = FinanceState(savingsGoals = listOf(active, archived), savingsContributions = contributions),
            financeLoading = false,
            financeError = null,
            referenceDate = LocalDate.of(2026, 11, 20)
        )

        assertEquals(3_000_000L, snap.savingsOverview.totalSaved)
        assertEquals(10_000_000L, snap.savingsOverview.totalTarget)
        assertEquals(0.3f, snap.savingsOverview.overallProgress, 0.0001f)
    }

    @Test
    fun `16_noDoubleCountingOfContributionsOrTransfersAcrossAllMetrics`() {
        val finance = FinanceState(
            wallets = listOf(
                FinanceWallet("w1", "Ví 1", WalletKind.CASH, 5_000_000L),
                FinanceWallet("w2", "Ví 2", WalletKind.BANK, 5_000_000L)
            ),
            budgets = listOf(MonthlyBudget("2026-11", null, 3_000_000L)),
            assignments = mapOf(1L to "w1"),
            transfers = listOf(WalletTransfer("t1", "w1", "w2", 2_000_000L, "2026-11-12")),
            savingsGoals = listOf(SavingsGoal("g1", "Quỹ dự phòng", 15_000_000L, 1_000_000L, "2027-12-01")),
            savingsContributions = listOf(GoalContribution("c1", "g1", 4_000_000L, "2026-11-12", walletId = "w2"))
        )
        val transactions = listOf(tx(1, 500_000L, TransactionTypeUi.EXPENSE, "Ăn uống", "12/11/2026"))
        val snap = buildDashboardFinanceSnapshot(
            transactions, false, null, finance, false, null, LocalDate.of(2026, 11, 20)
        )

        assertEquals(500_000L, snap.monthSummary.expense)
        assertEquals(0L, snap.monthSummary.income)
        assertEquals(2_500_000L, snap.overallBudgetEvaluation!!.remaining)
        assertEquals(2_500_000L, snap.walletSummary.perWalletBalances["w1"])
        assertEquals(7_000_000L, snap.walletSummary.perWalletBalances["w2"])
        assertEquals(9_500_000L, snap.walletSummary.totalBalance)
        assertEquals(5_000_000L, snap.savingsOverview.totalSaved)
    }

    @Test
    fun `17_longArithmeticOverflow setsOverflowFlagsAndNeverShowsWrappedNegativeNumbers`() {
        val hugeTransactions = listOf(
            tx(1, Long.MAX_VALUE - 10L, TransactionTypeUi.EXPENSE, "Ăn uống", "10/11/2026"),
            tx(2, 100L, TransactionTypeUi.EXPENSE, "Ăn uống", "10/11/2026"),
            tx(3, 500L, TransactionTypeUi.INCOME, "Thu nhập", "10/11/2026")
        )
        val summary = summarizeSpending(hugeTransactions, reportingRange(LocalDate.of(2026, 11, 1), ReportingPeriod.MONTH))
        assertTrue(summary.hasOverflow)
        assertEquals(0L, summary.expense)
        assertNull(summary.netCashFlow)

        val trend = safeSpendingTrend(hugeTransactions, LocalDate.of(2026, 11, 1), ReportingPeriod.YEAR)
        assertTrue(trend.hasOverflow)

        val finance = FinanceState(
            wallets = listOf(
                FinanceWallet("w1", "Ví 1", WalletKind.CASH, Long.MAX_VALUE - 10L),
                FinanceWallet("w2", "Ví 2", WalletKind.BANK, 500L)
            ),
            budgets = listOf(MonthlyBudget("2026-11", null, 1_000_000L)),
            assignments = mapOf(3L to "w1"),
            savingsGoals = listOf(
                SavingsGoal("g1", "Siêu lớn", 999_999_999_999_999L, Long.MAX_VALUE - 5L, "2030-01-01")
            ),
            savingsContributions = listOf(
                GoalContribution("c1", "g1", 100L, "2026-11-10")
            )
        )

        assertEquals(500L, finance.safeWalletBalance("w2", emptyList()))
        assertNull(finance.safeTotalWalletBalance(emptyList()))
        assertNull(finance.safeWalletBalance("w1", listOf(tx(3, 500L, TransactionTypeUi.INCOME))))
        val budgetEval = evaluateBudget(1_000_000L, summary.expense, hasOverflow = summary.hasOverflow)
        assertFalse(budgetEval.isAvailable)
        assertNull(budgetEval.spent)
        assertNull(budgetEval.remaining)

        val snap = buildDashboardFinanceSnapshot(
            hugeTransactions, false, null, finance, false, null, LocalDate.of(2026, 11, 15)
        )
        assertTrue(snap.monthSummary.hasOverflow)
        assertFalse(snap.overallBudgetEvaluation!!.isAvailable)
        assertTrue(snap.walletSummary.hasOverflow)
        assertNull(snap.walletSummary.totalBalance)
        assertTrue(snap.savingsOverview.hasOverflow)
        assertEquals(1.0f, finance.savingsGoals.single().progressPercentage(finance.savingsContributions), 0.0001f)
        assertEquals(0L, finance.savingsGoals.single().remainingAmount(finance.savingsContributions))
    }

    @Test
    fun `18_dashboardAndAnalyticsConsistency matchForSameMonthAndOrderRecentByDateThenTimeThenId`() {
        val transactions = listOf(
            tx(10, 100_000L, TransactionTypeUi.EXPENSE, "Ăn uống", "20/11/2026", time = "08:00", title = "Sáng"),
            tx(5, 250_000L, TransactionTypeUi.EXPENSE, "Di chuyển", "20/11/2026", time = "19:30", title = "Tối"),
            tx(12, 400_000L, TransactionTypeUi.EXPENSE, "Mua sắm", "18/11/2026", time = "12:00", title = "Hôm kia"),
            tx(15, 2_000_000L, TransactionTypeUi.INCOME, "Thu nhập", "01/11/2026", time = "09:00", title = "Lương")
        )
        val ref = LocalDate.of(2026, 11, 20)
        val dashboardSnap = buildDashboardFinanceSnapshot(
            transactions, false, null, FinanceState(), false, null, ref
        )
        val analyticsSummary = summarizeSpending(transactions, reportingRange(ref.withDayOfMonth(1), ReportingPeriod.MONTH))

        assertEquals(analyticsSummary, dashboardSnap.monthSummary)
        assertEquals(listOf(5L, 10L), dashboardSnap.recentTransactions.map { it.id })
        assertEquals(
            sortTransactionsNewestFirst(transactions).take(2).map { it.id },
            dashboardSnap.recentTransactions.map { it.id }
        )
        // SpendingSummary equals wallet-agnostic trend sum
        assertEquals(
            analyticsSummary.expense,
            safeSpendingTrend(transactions, ref.withDayOfMonth(1), ReportingPeriod.MONTH).points.sumOf { it.amount }
        )

        // Error or loading store states never expose misleading zero totals as ready
        val loadingSnap = buildDashboardFinanceSnapshot(
            transactions, transactionsLoading = true, transactionsError = null,
            financeState = FinanceState(budgets = listOf(MonthlyBudget("2026-11", null, 1_000_000L))),
            financeLoading = false, financeError = null, referenceDate = ref
        )
        assertFalse(loadingSnap.transactionsReady)
        assertFalse(loadingSnap.overallBudgetEvaluation!!.isAvailable)
        assertNull(loadingSnap.walletSummary.totalBalance)
    }

    @Test
    fun `19_emptyStateAccuracy returnsZeroCashFlowEmptyCategoriesAndNullBudget`() {
        val ref = LocalDate.of(2026, 11, 15)
        val snap = buildDashboardFinanceSnapshot(
            transactions = emptyList(),
            transactionsLoading = false,
            transactionsError = null,
            financeState = FinanceState(),
            financeLoading = false,
            financeError = null,
            referenceDate = ref
        )

        assertTrue(snap.transactionsReady)
        assertTrue(snap.financeReady)
        assertEquals(0L, snap.monthSummary.income)
        assertEquals(0L, snap.monthSummary.expense)
        assertEquals(0L, snap.netCashFlowThisMonth)
        assertTrue(snap.monthSummary.categories.isEmpty())
        assertEquals(0L, snap.weekSummary.expense)
        assertNull(snap.overallBudget)
        assertNull(snap.overallBudgetEvaluation)
        assertTrue(snap.recentTransactions.isEmpty())
        assertEquals(0L, snap.walletSummary.totalBalance)
        assertEquals(0L, snap.savingsOverview.totalSaved)
        assertEquals(0L, snap.savingsOverview.totalTarget)
        assertEquals(0f, snap.savingsOverview.overallProgress, 0.0001f)
    }

    @Test
    fun `20_localDashboardCalculationsMakeZeroRemoteApiCallsAndTriggerNoSync`() {
        var remoteCallCount = 0
        val spyApi = object : TransactionApi {
            override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> {
                remoteCallCount++; error("Remote API must not be called")
            }
            override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> {
                remoteCallCount++; error("Remote API must not be called")
            }
            override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> {
                remoteCallCount++; error("Remote API must not be called")
            }
            override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto): Response<TransactionDto> {
                remoteCallCount++; error("Remote API must not be called")
            }
            override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> {
                remoteCallCount++; error("Remote API must not be called")
            }
        }
        val remoteRepo = RemoteTransactionRepository(spyApi) {
            AuthSessionSnapshot("token", "1", Long.MAX_VALUE)
        }

        val snap = buildDashboardFinanceSnapshot(
            transactions = listOf(tx(1, 100_000L, dateLabel = "20/11/2026")),
            transactionsLoading = false,
            transactionsError = null,
            financeState = FinanceState(
                wallets = listOf(FinanceWallet("w1", "Cash", WalletKind.CASH, 500_000L)),
                assignments = mapOf(1L to "w1")
            ),
            financeLoading = false,
            financeError = null,
            referenceDate = LocalDate.of(2026, 11, 20)
        )

        assertEquals(100_000L, snap.monthSummary.expense)
        assertEquals(0, remoteCallCount)
        assertEquals(RemoteTransactionState.Idle, remoteRepo.state)

        val forbiddenTypes = setOf(
            RemoteTransactionRepository::class.java,
            TransactionApi::class.java,
            ApiClient::class.java
        )
        listOf(
            "com.moneylens.app.data.DashboardFinanceSummaryKt",
            "com.moneylens.app.data.SpendingSummaryKt"
        ).forEach { className ->
            Class.forName(className).declaredMethods.forEach { method ->
                assertFalse(
                    "$className#${method.name} must not accept remote types",
                    method.parameterTypes.any { it in forbiddenTypes }
                )
                assertFalse(
                    "$className#${method.name} must not return remote types",
                    method.returnType in forbiddenTypes
                )
            }
        }
    }
}
