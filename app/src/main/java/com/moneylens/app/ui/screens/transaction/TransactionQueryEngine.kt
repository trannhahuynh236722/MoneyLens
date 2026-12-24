package com.moneylens.app.ui.screens.transaction

import com.moneylens.app.data.ReportingPeriod
import com.moneylens.app.data.localDate
import com.moneylens.app.data.reportingRange
import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class TransactionTypeFilter(val label: String) {
    ALL("Mọi loại"),
    EXPENSE("Chi tiêu"),
    INCOME("Thu nhập")
}

enum class TransactionPeriodFilter(val label: String) {
    ALL("Tất cả thời gian"),
    MONTH("Tháng này"),
    QUARTER("Quý này"),
    YEAR("Năm nay")
}

enum class TransactionSortOption(val label: String) {
    NEWEST("Mới nhất"),
    OLDEST("Cũ nhất"),
    AMOUNT_ASC("Số tiền tăng"),
    AMOUNT_DESC("Số tiền giảm")
}

private val COMBINING_DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
private val TIME_FORMAT_H_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")
private val TIME_FORMAT_H_MM_SS: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm:ss")

internal fun normalizeSearchText(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val decomposed = Normalizer.normalize(trimmed, Normalizer.Form.NFD)
    return COMBINING_DIACRITICS_REGEX.replace(decomposed, "")
        .replace('đ', 'd')
        .replace('Đ', 'D')
        .lowercase(Locale.ROOT)
}

internal fun TransactionUi.parsedTimeOrNull(): LocalTime? {
    val trimmed = time.trim()
    if (trimmed.isEmpty()) return null
    return runCatching { LocalTime.parse(trimmed, TIME_FORMAT_H_MM) }.getOrNull()
        ?: runCatching { LocalTime.parse(trimmed, TIME_FORMAT_H_MM_SS) }.getOrNull()
}

fun matchesTransactionSearch(transaction: TransactionUi, rawQuery: String): Boolean {
    val trimmed = rawQuery.trim()
    if (trimmed.isEmpty()) return true

    val normalizedQuery = normalizeSearchText(trimmed)
    if (normalizedQuery.isEmpty()) return true

    val textMatch = listOfNotNull(
        transaction.title,
        transaction.category,
        transaction.merchant,
        transaction.note
    ).any { field -> normalizeSearchText(field).contains(normalizedQuery) }
    if (textMatch) return true

    val isNumericQuery = trimmed.all {
        it.isDigit() || it == '.' || it == ',' || it == 'đ' || it == '₫' || it.isWhitespace()
    }
    if (isNumericQuery) {
        val digits = trimmed.filter(Char::isDigit)
        if (digits.isNotEmpty() && transaction.amount.toString().contains(digits)) {
            return true
        }
    }
    return false
}

fun matchesTransactionPeriod(
    transaction: TransactionUi,
    periodFilter: TransactionPeriodFilter,
    referenceDate: LocalDate = LocalDate.now()
): Boolean {
    val period = when (periodFilter) {
        TransactionPeriodFilter.ALL -> return true
        TransactionPeriodFilter.MONTH -> ReportingPeriod.MONTH
        TransactionPeriodFilter.QUARTER -> ReportingPeriod.QUARTER
        TransactionPeriodFilter.YEAR -> ReportingPeriod.YEAR
    }
    val parsed = transaction.localDate() ?: return false
    return parsed in reportingRange(referenceDate, period)
}

private val NEWEST_COMPARATOR = Comparator<TransactionUi> { a, b ->
    val dateA = a.localDate()
    val dateB = b.localDate()
    when {
        dateA != null && dateB == null -> return@Comparator -1
        dateA == null && dateB != null -> return@Comparator 1
        dateA != null && dateB != null && dateA != dateB -> return@Comparator dateB.compareTo(dateA)
    }

    val timeA = a.parsedTimeOrNull()
    val timeB = b.parsedTimeOrNull()
    when {
        timeA != null && timeB == null -> return@Comparator -1
        timeA == null && timeB != null -> return@Comparator 1
        timeA != null && timeB != null && timeA != timeB -> return@Comparator timeB.compareTo(timeA)
    }

    b.id.compareTo(a.id)
}

private val OLDEST_COMPARATOR = Comparator<TransactionUi> { a, b ->
    val dateA = a.localDate()
    val dateB = b.localDate()
    when {
        dateA != null && dateB == null -> return@Comparator -1
        dateA == null && dateB != null -> return@Comparator 1
        dateA != null && dateB != null && dateA != dateB -> return@Comparator dateA.compareTo(dateB)
    }

    val timeA = a.parsedTimeOrNull()
    val timeB = b.parsedTimeOrNull()
    when {
        timeA != null && timeB == null -> return@Comparator -1
        timeA == null && timeB != null -> return@Comparator 1
        timeA != null && timeB != null && timeA != timeB -> return@Comparator timeA.compareTo(timeB)
    }

    a.id.compareTo(b.id)
}

fun queryLocalTransactions(
    transactions: List<TransactionUi>,
    query: String = "",
    category: String = "Tất cả",
    typeFilter: TransactionTypeFilter = TransactionTypeFilter.ALL,
    periodFilter: TransactionPeriodFilter = TransactionPeriodFilter.ALL,
    sortOption: TransactionSortOption = TransactionSortOption.NEWEST,
    referenceDate: LocalDate = LocalDate.now()
): List<TransactionUi> {
    val filtered = transactions.filter { item ->
        val matchesType = when (typeFilter) {
            TransactionTypeFilter.ALL -> true
            TransactionTypeFilter.EXPENSE -> item.type == TransactionTypeUi.EXPENSE
            TransactionTypeFilter.INCOME -> item.type == TransactionTypeUi.INCOME
        }
        val matchesCategory = category == "Tất cả" || item.category == category
        matchesType &&
            matchesCategory &&
            matchesTransactionPeriod(item, periodFilter, referenceDate) &&
            matchesTransactionSearch(item, query)
    }

    val comparator = when (sortOption) {
        TransactionSortOption.NEWEST -> NEWEST_COMPARATOR
        TransactionSortOption.OLDEST -> OLDEST_COMPARATOR
        TransactionSortOption.AMOUNT_ASC -> compareBy<TransactionUi> { it.amount }.then(NEWEST_COMPARATOR)
        TransactionSortOption.AMOUNT_DESC -> compareByDescending<TransactionUi> { it.amount }.then(NEWEST_COMPARATOR)
    }
    return filtered.sortedWith(comparator)
}

fun sortTransactionsNewestFirst(transactions: List<TransactionUi>): List<TransactionUi> =
    transactions.sortedWith(NEWEST_COMPARATOR)
