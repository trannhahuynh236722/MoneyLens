package com.moneylens.app.data

import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

enum class ReportingPeriod(val label: String) { MONTH("Tháng"), QUARTER("Quý"), YEAR("Năm") }

data class DateRange(val start: LocalDate, val endExclusive: LocalDate) {
    operator fun contains(date: LocalDate) = !date.isBefore(start) && date.isBefore(endExclusive)
}

fun reportingRange(anchor: LocalDate, period: ReportingPeriod): DateRange {
    val start = when (period) {
        ReportingPeriod.MONTH -> anchor.withDayOfMonth(1)
        ReportingPeriod.QUARTER -> LocalDate.of(anchor.year, ((anchor.monthValue - 1) / 3) * 3 + 1, 1)
        ReportingPeriod.YEAR -> LocalDate.of(anchor.year, 1, 1)
    }
    return DateRange(
        start,
        when (period) {
            ReportingPeriod.MONTH -> start.plusMonths(1)
            ReportingPeriod.QUARTER -> start.plusMonths(3)
            ReportingPeriod.YEAR -> start.plusYears(1)
        }
    )
}

private val transactionDateFormat = DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT)

fun TransactionUi.localDate(): LocalDate? = runCatching { LocalDate.parse(dateLabel, transactionDateFormat) }.getOrNull()

internal fun safeAddLong(a: Long, b: Long): Long? = try {
    Math.addExact(a, b)
} catch (_: ArithmeticException) {
    null
}

internal fun safeSubtractLong(a: Long, b: Long): Long? = try {
    Math.subtractExact(a, b)
} catch (_: ArithmeticException) {
    null
}

data class SpendingSummary(
    val income: Long,
    val expense: Long,
    val categories: Map<String, Long>,
    val dailyExpenses: Map<LocalDate, Long>,
    val invalidDateCount: Int,
    val hasOverflow: Boolean = false
) {
    val netCashFlow: Long?
        get() = if (hasOverflow) null else safeSubtractLong(income, expense)
}

/** Derived from the current immutable store snapshot: add/edit/delete immediately recompute totals. */
fun summarizeSpending(transactions: List<TransactionUi>, range: DateRange): SpendingSummary {
    val dated = transactions.mapNotNull { item -> item.localDate()?.let { it to item } }
    val selected = dated.filter { it.first in range }

    var incomeTotal = 0L
    var expenseTotal = 0L
    var overflow = false
    val categoryTotals = linkedMapOf<String, Long>()
    val dailyTotals = linkedMapOf<LocalDate, Long>()

    for ((date, item) in selected) {
        if (item.amount < 0L) {
            overflow = true
            continue
        }
        when (item.type) {
            TransactionTypeUi.INCOME -> {
                val nextIncome = safeAddLong(incomeTotal, item.amount)
                if (nextIncome == null) {
                    overflow = true
                } else {
                    incomeTotal = nextIncome
                }
            }
            TransactionTypeUi.EXPENSE -> {
                val nextExpense = safeAddLong(expenseTotal, item.amount)
                if (nextExpense == null) {
                    overflow = true
                } else {
                    expenseTotal = nextExpense
                }

                val currentCat = categoryTotals[item.category] ?: 0L
                val nextCat = safeAddLong(currentCat, item.amount)
                if (nextCat == null) {
                    overflow = true
                } else {
                    categoryTotals[item.category] = nextCat
                }

                val currentDay = dailyTotals[date] ?: 0L
                val nextDay = safeAddLong(currentDay, item.amount)
                if (nextDay == null) {
                    overflow = true
                } else {
                    dailyTotals[date] = nextDay
                }
            }
        }
    }

    val sortedCategories = if (overflow) {
        emptyMap()
    } else {
        categoryTotals.toList().sortedByDescending { it.second }.toMap()
    }

    return SpendingSummary(
        income = if (overflow) 0L else incomeTotal,
        expense = if (overflow) 0L else expenseTotal,
        categories = sortedCategories,
        dailyExpenses = if (overflow) emptyMap() else dailyTotals,
        invalidDateCount = transactions.size - dated.size,
        hasOverflow = overflow
    )
}

data class TrendPoint(val label: String, val amount: Long)

data class SpendingTrendResult(
    val points: List<TrendPoint>,
    val hasOverflow: Boolean
)

fun safeSpendingTrend(transactions: List<TransactionUi>, anchor: LocalDate, period: ReportingPeriod): SpendingTrendResult {
    val range = reportingRange(anchor, period)
    return if (period == ReportingPeriod.MONTH) {
        val summary = summarizeSpending(transactions, range)
        val points = (0 until YearMonth.from(anchor).lengthOfMonth()).map { offset ->
            val day = range.start.plusDays(offset.toLong())
            TrendPoint(day.dayOfMonth.toString(), summary.dailyExpenses[day] ?: 0L)
        }
        SpendingTrendResult(points = points, hasOverflow = summary.hasOverflow)
    } else {
        val months = if (period == ReportingPeriod.QUARTER) 3 else 12
        var anyOverflow = false
        val points = (0 until months).map { offset ->
            val month = range.start.plusMonths(offset.toLong())
            val monthSummary = summarizeSpending(transactions, DateRange(month, month.plusMonths(1)))
            if (monthSummary.hasOverflow) anyOverflow = true
            TrendPoint("T${month.monthValue}", monthSummary.expense)
        }
        SpendingTrendResult(points = points, hasOverflow = anyOverflow)
    }
}

fun spendingTrend(transactions: List<TransactionUi>, anchor: LocalDate, period: ReportingPeriod): List<TrendPoint> {
    return safeSpendingTrend(transactions, anchor, period).points
}

fun periodLabel(anchor: LocalDate, period: ReportingPeriod) = when (period) {
    ReportingPeriod.MONTH -> "Tháng ${anchor.monthValue}, ${anchor.year}"
    ReportingPeriod.QUARTER -> "Quý ${(anchor.monthValue - 1) / 3 + 1}, ${anchor.year}"
    ReportingPeriod.YEAR -> "Năm ${anchor.year}"
}
