package com.moneylens.app

import com.moneylens.app.data.*
import com.moneylens.app.ui.screens.transaction.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class SpendingSummaryTest {
    private fun item(id: Long, amount: Long, category: String = "Ăn uống", date: String = "06/11/2026", type: TransactionTypeUi = TransactionTypeUi.EXPENSE) =
        TransactionUi(id, "Test", category, amount, type, date, "00:00", iconKey = "restaurant")
    private val november = reportingRange(LocalDate.of(2026, 11, 6), ReportingPeriod.MONTH)

    @Test fun totalsSeparateIncomeExpenseAndCategoryAcrossPeriodBoundaries() {
        val rows = listOf(item(1, 100), item(2, 200, "Di chuyển"), item(3, 50),
            item(4, 1000, type = TransactionTypeUi.INCOME), item(5, 400, date = "31/10/2026"), item(6, 500, date = "01/12/2026"))
        val result = summarizeSpending(rows, november)
        assertEquals(350L, result.expense)
        assertEquals(1000L, result.income)
        assertEquals(mapOf("Di chuyển" to 200L, "Ăn uống" to 150L), result.categories)
        assertEquals(350L, result.dailyExpenses[LocalDate.of(2026, 11, 6)])
        assertEquals(1250L, summarizeSpending(rows, reportingRange(november.start, ReportingPeriod.QUARTER)).expense)
    }

    @Test fun quarterYearAndLeapDayBoundariesAreExclusive() {
        val range = reportingRange(LocalDate.of(2024, 2, 29), ReportingPeriod.QUARTER)
        assertEquals(LocalDate.of(2024, 1, 1), range.start)
        assertEquals(LocalDate.of(2024, 4, 1), range.endExclusive)
        assertTrue(LocalDate.of(2024, 2, 29) in range)
        assertFalse(LocalDate.of(2024, 4, 1) in range)
        val year = reportingRange(LocalDate.of(2024, 12, 31), ReportingPeriod.YEAR)
        assertEquals(LocalDate.of(2025, 1, 1), year.endExclusive)
    }

    @Test fun emptyAndInvalidDatesDoNotInventChartValues() {
        val summary = summarizeSpending(listOf(item(1, 90, date = "31/02/2026")), november)
        assertEquals(0L, summary.income)
        assertEquals(0L, summary.expense)
        assertTrue(summary.categories.isEmpty())
        assertEquals(1, summary.invalidDateCount)
        val points = spendingTrend(emptyList(), november.start, ReportingPeriod.MONTH)
        assertEquals(30, points.size)
        assertTrue(points.all { it.amount == 0L })
    }

    @Test fun addEditMoveBetweenPeriodsAndDeleteRecomputeFromCurrentSnapshot() {
        var rows = listOf(item(1, 100))
        rows = rows + item(2, 200)
        assertEquals(300L, summarizeSpending(rows, november).expense)
        rows = rows.map { if (it.id == 2L) it.copy(amount = 500, category = "Mua sắm") else it }
        assertEquals(600L, summarizeSpending(rows, november).expense)
        assertEquals(500L, summarizeSpending(rows, november).categories["Mua sắm"])
        rows = rows.map { if (it.id == 2L) it.copy(dateLabel = "01/12/2026") else it }
        assertEquals(100L, summarizeSpending(rows, november).expense)
        rows = rows.filterNot { it.id == 1L }
        assertEquals(0L, summarizeSpending(rows, november).expense)
        assertTrue(summarizeSpending(rows, november).categories.isEmpty())
    }

    @Test fun trendSumMatchesSelectedPeriodForAllFilters() {
        val rows = listOf(item(1, 120), item(2, 70, date = "01/10/2026"), item(3, 300, date = "01/01/2026"))
        ReportingPeriod.entries.forEach { period ->
            assertEquals(summarizeSpending(rows, reportingRange(november.start, period)).expense,
                spendingTrend(rows, november.start, period).sumOf { it.amount })
        }
    }
}
