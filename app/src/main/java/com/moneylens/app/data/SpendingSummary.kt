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
    return DateRange(start, when (period) {
        ReportingPeriod.MONTH -> start.plusMonths(1)
        ReportingPeriod.QUARTER -> start.plusMonths(3)
        ReportingPeriod.YEAR -> start.plusYears(1)
    })
}
private val transactionDateFormat = DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT)
fun TransactionUi.localDate(): LocalDate? = runCatching { LocalDate.parse(dateLabel, transactionDateFormat) }.getOrNull()
data class SpendingSummary(
    val income: Long, val expense: Long, val categories: Map<String, Long>,
    val dailyExpenses: Map<LocalDate, Long>, val invalidDateCount: Int
)
/** Derived from the current immutable store snapshot: add/edit/delete immediately recompute totals. */
fun summarizeSpending(transactions: List<TransactionUi>, range: DateRange): SpendingSummary {
    val dated = transactions.mapNotNull { item -> item.localDate()?.let { it to item } }
    val selected = dated.filter { it.first in range }
    val expenses = selected.filter { it.second.type == TransactionTypeUi.EXPENSE }
    return SpendingSummary(
        selected.filter { it.second.type == TransactionTypeUi.INCOME }.sumOf { it.second.amount },
        expenses.sumOf { it.second.amount },
        expenses.groupBy { it.second.category }.mapValues { (_, items) -> items.sumOf { it.second.amount } }
            .toList().sortedByDescending { it.second }.toMap(),
        expenses.groupBy { it.first }.mapValues { (_, items) -> items.sumOf { it.second.amount } },
        transactions.size - dated.size
    )
}
data class TrendPoint(val label: String, val amount: Long)
fun spendingTrend(transactions: List<TransactionUi>, anchor: LocalDate, period: ReportingPeriod): List<TrendPoint> {
    val range = reportingRange(anchor, period)
    val summary = summarizeSpending(transactions, range)
    return if (period == ReportingPeriod.MONTH) {
        (0 until YearMonth.from(anchor).lengthOfMonth()).map { offset ->
            val day = range.start.plusDays(offset.toLong())
            TrendPoint(day.dayOfMonth.toString(), summary.dailyExpenses[day] ?: 0)
        }
    } else {
        val months = if (period == ReportingPeriod.QUARTER) 3 else 12
        (0 until months).map { offset ->
            val month = range.start.plusMonths(offset.toLong())
            TrendPoint("T${month.monthValue}", summarizeSpending(transactions,
                DateRange(month, month.plusMonths(1))).expense)
        }
    }
}
fun periodLabel(anchor: LocalDate, period: ReportingPeriod) = when (period) {
    ReportingPeriod.MONTH -> "Tháng ${anchor.monthValue}, ${anchor.year}"
    ReportingPeriod.QUARTER -> "Quý ${(anchor.monthValue - 1) / 3 + 1}, ${anchor.year}"
    ReportingPeriod.YEAR -> "Năm ${anchor.year}"
}
