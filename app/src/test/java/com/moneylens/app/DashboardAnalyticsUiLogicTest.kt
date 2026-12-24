package com.moneylens.app

import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.MonthlyBudget
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.RemoteTransactionState
import com.moneylens.app.data.ReportingPeriod
import com.moneylens.app.data.TrendPoint
import com.moneylens.app.data.buildDashboardFinanceSnapshot
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import com.moneylens.app.data.reportingRange
import com.moneylens.app.data.safeSpendingTrend
import com.moneylens.app.data.summarizeSpending
import retrofit2.Response
import com.moneylens.app.ui.screens.analytics.formatDonutCenterTotal
import com.moneylens.app.ui.screens.analytics.formatNetCashFlowAmount
import com.moneylens.app.ui.screens.analytics.selectVisibleTrendLabels
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DashboardAnalyticsUiLogicTest {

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
    fun `formatDonutCenterTotal formats subMillion million and billion cleanly`() {
        assertEquals("400.000đ" to null, formatDonutCenterTotal(400_000L))
        assertEquals("1,25" to "triệu đồng", formatDonutCenterTotal(1_250_000L))
        assertEquals("2,50" to "tỷ đồng", formatDonutCenterTotal(2_500_000_000L))
    }

    @Test
    fun `formatNetCashFlowAmount handles positive negative null and minValue safely`() {
        assertEquals("+500.000đ", formatNetCashFlowAmount(500_000L))
        assertEquals("-250.000đ", formatNetCashFlowAmount(-250_000L))
        assertEquals("—", formatNetCashFlowAmount(null))
        assertEquals("—", formatNetCashFlowAmount(Long.MIN_VALUE))
    }

    @Test
    fun `selectVisibleTrendLabels reduces crowded year axis labels on compact or largeText`() {
        val yearPoints = (1..12).map { TrendPoint("T$it", it * 10_000L) }
        assertEquals(12, selectVisibleTrendLabels(yearPoints, compact = false, largeText = false).size)

        val compactLabels = selectVisibleTrendLabels(yearPoints, compact = true, largeText = false)
        assertTrue(compactLabels.size < 12)
        assertEquals("T1", compactLabels.first().label)
        assertEquals("T12", compactLabels.last().label)

        val largeTextLabels = selectVisibleTrendLabels(yearPoints, compact = false, largeText = true)
        assertTrue(largeTextLabels.size < 12)
        assertEquals("T1", largeTextLabels.first().label)
        assertEquals("T12", largeTextLabels.last().label)

        val monthPoints = (1..30).map { TrendPoint("$it", 0L) }
        val monthLabels = selectVisibleTrendLabels(monthPoints, compact = false, largeText = false)
        assertTrue(monthLabels.size <= 6)
        assertEquals("1", monthLabels.first().label)
        assertEquals("30", monthLabels.last().label)
    }

    @Test
    fun `homeSnapshot distinguishes unset withinLimit overspent loading error and overflow states`() {
        val ref = LocalDate.of(2026, 11, 18)
        val txs = listOf(tx(1, 600_000L, dateLabel = "18/11/2026"))

        val unset = buildDashboardFinanceSnapshot(txs, false, null, FinanceState(), false, null, ref)
        assertNull(unset.overallBudgetEvaluation)
        assertTrue(unset.financeReady)
        assertTrue(unset.transactionsReady)

        val withinFinance = FinanceState(budgets = listOf(MonthlyBudget("2026-11", null, 1_000_000L)))
        val within = buildDashboardFinanceSnapshot(txs, false, null, withinFinance, false, null, ref)
        assertFalse(within.overallBudgetEvaluation!!.isOverspent)
        assertEquals(400_000L, within.overallBudgetEvaluation.remaining)
        assertEquals(60, within.overallBudgetEvaluation.usagePercent)

        val overspentFinance = FinanceState(budgets = listOf(MonthlyBudget("2026-11", null, 500_000L)))
        val overspent = buildDashboardFinanceSnapshot(txs, false, null, overspentFinance, false, null, ref)
        assertTrue(overspent.overallBudgetEvaluation!!.isOverspent)
        assertEquals(-100_000L, overspent.overallBudgetEvaluation.remaining)
        assertEquals(120, overspent.overallBudgetEvaluation.usagePercent)

        val loading = buildDashboardFinanceSnapshot(emptyList(), true, null, FinanceState(), true, null, ref)
        assertFalse(loading.transactionsReady)
        assertFalse(loading.financeReady)

        val error = buildDashboardFinanceSnapshot(emptyList(), false, "Read fail", FinanceState(), false, "Finance fail", ref)
        assertFalse(error.transactionsReady)
        assertFalse(error.financeReady)

        val overflowTxs = listOf(
            tx(1, Long.MAX_VALUE - 10L, dateLabel = "10/11/2026"),
            tx(2, 100L, dateLabel = "11/11/2026")
        )
        val overflow = buildDashboardFinanceSnapshot(overflowTxs, false, null, withinFinance, false, null, ref)
        assertTrue(overflow.monthSummary.hasOverflow)
    }

    @Test
    fun `analyticsSummaryAndTrend stayConsistentAcrossPeriodsAndLeaveRemoteRepoIdle`() {
        var apiCalls = 0
        val throwingApi = object : TransactionApi {
            override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> {
                apiCalls++; error("Remote API must not be called")
            }
            override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> {
                apiCalls++; error("Remote API must not be called")
            }
            override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> {
                apiCalls++; error("Remote API must not be called")
            }
            override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto): Response<TransactionDto> {
                apiCalls++; error("Remote API must not be called")
            }
            override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> {
                apiCalls++; error("Remote API must not be called")
            }
        }
        val remoteRepo = RemoteTransactionRepository(api = throwingApi, sessionProvider = { null })

        val txs = listOf(
            tx(1, 500_000L, TransactionTypeUi.EXPENSE, "Ăn uống", "05/10/2026"),
            tx(2, 300_000L, TransactionTypeUi.EXPENSE, "Di chuyển", "12/11/2026"),
            tx(3, 200_000L, TransactionTypeUi.EXPENSE, "Mua sắm", "20/11/2026"),
            tx(4, 1_500_000L, TransactionTypeUi.INCOME, "Thu nhập", "01/11/2026"),
            tx(5, 90_000L, TransactionTypeUi.EXPENSE, "Khác", "31/02/2026")
        )
        val novAnchor = LocalDate.of(2026, 11, 1)

        val monthSummary = summarizeSpending(txs, reportingRange(novAnchor, ReportingPeriod.MONTH))
        val monthTrend = safeSpendingTrend(txs, novAnchor, ReportingPeriod.MONTH)
        assertEquals(500_000L, monthSummary.expense)
        assertEquals(1_500_000L, monthSummary.income)
        assertEquals(1_000_000L, monthSummary.netCashFlow)
        assertEquals(1, monthSummary.invalidDateCount)
        assertEquals(monthSummary.expense, monthTrend.points.sumOf { it.amount })

        val quarterSummary = summarizeSpending(txs, reportingRange(novAnchor, ReportingPeriod.QUARTER))
        val quarterTrend = safeSpendingTrend(txs, novAnchor, ReportingPeriod.QUARTER)
        assertEquals(1_000_000L, quarterSummary.expense)
        assertEquals(quarterSummary.expense, quarterTrend.points.sumOf { it.amount })

        val yearSummary = summarizeSpending(txs, reportingRange(novAnchor, ReportingPeriod.YEAR))
        val yearTrend = safeSpendingTrend(txs, novAnchor, ReportingPeriod.YEAR)
        assertEquals(1_000_000L, yearSummary.expense)
        assertEquals(yearSummary.expense, yearTrend.points.sumOf { it.amount })

        assertEquals(0, apiCalls)
        assertTrue(remoteRepo.state is RemoteTransactionState.AuthenticationRequired)
    }
}
