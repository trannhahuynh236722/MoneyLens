package com.moneylens.app.ui.screens.home

import com.moneylens.app.data.BudgetEvaluation
import com.moneylens.app.data.DateRange
import com.moneylens.app.data.FinanceCategory
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.RemoteBudgetCalculationStatus
import com.moneylens.app.data.RemoteFinanceCategory
import com.moneylens.app.data.RemoteMonthlyBudgetSummary
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.data.allCategories
import com.moneylens.app.data.evaluateBudget
import com.moneylens.app.data.localDate
import com.moneylens.app.data.money
import com.moneylens.app.data.overallBudget
import com.moneylens.app.data.safeAddLong
import com.moneylens.app.data.smartsnap.TransactionMediaRecord
import com.moneylens.app.data.summarizeSpending
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.displayTitle
import com.moneylens.app.ui.screens.transaction.sortTransactionsNewestFirst
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class HomePeriodOption(val label: String, val monthOffset: Long) {
    THIS_MONTH("Tháng này", 0L),
    LAST_MONTH("Tháng trước", 1L),
    TWO_MONTHS_AGO("2 tháng trước", 2L);

    fun resolveMonth(referenceDate: LocalDate): YearMonth =
        YearMonth.from(referenceDate).minusMonths(monthOffset)
}

data class HomeOverviewRange(
    val start: LocalDate,
    val endInclusive: LocalDate,
) {
    val isSingleDay: Boolean get() = start == endInclusive

    val fullMonthOrNull: YearMonth?
        get() {
            val ym = YearMonth.from(start)
            return if (start == ym.atDay(1) && endInclusive == ym.atEndOfMonth()) ym else null
        }

    fun toDateRange(): DateRange = DateRange(start, endInclusive.plusDays(1))

    companion object {
        fun forMonth(month: YearMonth): HomeOverviewRange =
            HomeOverviewRange(month.atDay(1), month.atEndOfMonth())

        fun forPeriod(option: HomePeriodOption, referenceDate: LocalDate): HomeOverviewRange =
            forMonth(option.resolveMonth(referenceDate))
    }
}

enum class HomeSourceKind(val label: String) {
    PRODUCT_PHOTO("Ảnh sản phẩm"),
    RECEIPT("Hóa đơn"),
    MANUAL("Nhập thủ công")
}

data class HomeCaptureItem(
    val captureKey: String,
    val transactionId: Long,
    val title: String,
    val date: LocalDate,
    val timeLabel: String,
    val amount: Long,
    val sourceKind: HomeSourceKind,
    val filePath: String?,
    val isFileMissingOrInvalid: Boolean
)

data class HomeDaySummary(
    val date: LocalDate,
    val dayShortLabel: String,
    val dayDateLabel: String,
    val expenseTotal: Long,
    val transactionCount: Int,
    val captureCount: Int,
    val productCaptureCount: Int,
    val receiptCaptureCount: Int,
    val captures: List<HomeCaptureItem>,
    val transactions: List<HomeRecentTransactionUi>
)

data class HomeBudgetSummaryUi(
    val isSet: Boolean,
    val isLoading: Boolean,
    val isAvailable: Boolean,
    val limit: Long?,
    val spent: Long?,
    val remaining: Long?,
    val overspentAmount: Long?,
    val progressFraction: Float,
    val usagePercent: Int,
    val isNearLimit: Boolean,
    val isOverspent: Boolean,
    val errorMessage: String? = null
)

data class HomeMonthlyOverviewUi(
    val yearMonth: YearMonth,
    val isLoading: Boolean,
    val isAvailable: Boolean,
    val hasOverflow: Boolean,
    val incomeTotal: Long,
    val expenseTotal: Long,
    val invalidDateCount: Int,
    val errorMessage: String?,
    val budget: HomeBudgetSummaryUi,
    val range: HomeOverviewRange = HomeOverviewRange.forMonth(yearMonth),
)

data class HomeWeeklySnapshot(
    val weekStart: LocalDate,
    val weekEndInclusive: LocalDate,
    val isLoading: Boolean,
    val isAvailable: Boolean,
    val hasOverflow: Boolean,
    val weeklyExpenseTotal: Long,
    val weeklyTransactionCount: Int,
    val weeklyCaptureCount: Int,
    val maxDailyExpense: Long,
    val days: List<HomeDaySummary>,
    val captures: List<HomeCaptureItem>,
    val errorMessage: String? = null
)

data class HomeRecentTransactionUi(
    val id: Long,
    val isRemote: Boolean,
    val title: String,
    val categoryName: String,
    val iconKey: String,
    val colorIndex: Int,
    val amount: Long,
    val type: TransactionTypeUi,
    val date: LocalDate?,
    val timeLabel: String,
    val relativeTimeLabel: String,
    val sourceKind: HomeSourceKind,
    val sourceSubtitle: String,
    val imagePath: String?,
    val hasPhotoAttachment: Boolean,
    val isImageBroken: Boolean
)

private val DAY_MONTH_FORMATTER = DateTimeFormatter.ofPattern("dd/MM")
private val DAY_MONTH_YEAR_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm")

fun formatOverviewCardTitle(range: HomeOverviewRange): String {
    val fullMonth = range.fullMonthOrNull
    return when {
        fullMonth != null -> "Chi tiêu tháng ${fullMonth.monthValue}, ${fullMonth.year}"
        range.isSingleDay -> "Chi tiêu ngày ${range.start.format(DAY_MONTH_YEAR_FORMATTER)}"
        range.start.year == range.endInclusive.year ->
            "Chi tiêu ${range.start.format(DAY_MONTH_FORMATTER)} – ${range.endInclusive.format(DAY_MONTH_YEAR_FORMATTER)}"
        else ->
            "Chi tiêu ${range.start.format(DAY_MONTH_YEAR_FORMATTER)} – ${range.endInclusive.format(DAY_MONTH_YEAR_FORMATTER)}"
    }
}

fun formatOverviewPillLabel(range: HomeOverviewRange, referenceDate: LocalDate): String {
    val fullMonth = range.fullMonthOrNull
    if (fullMonth != null) {
        HomePeriodOption.entries.firstOrNull { it.resolveMonth(referenceDate) == fullMonth }?.let {
            return it.label
        }
        return "Tháng ${fullMonth.monthValue}/${fullMonth.year}"
    }
    return if (range.isSingleDay) {
        range.start.format(DAY_MONTH_FORMATTER)
    } else {
        "${range.start.format(DAY_MONTH_FORMATTER)} ~ ${range.endInclusive.format(DAY_MONTH_FORMATTER)}"
    }
}

fun formatRangePickerSummary(start: LocalDate, endInclusive: LocalDate?): String {
    val effectiveEnd = endInclusive ?: start
    return "${start.format(DAY_MONTH_YEAR_FORMATTER)} ~ ${effectiveEnd.format(DAY_MONTH_YEAR_FORMATTER)}"
}

fun resolveLocalReceiptFile(filesDir: File?, transactionId: Long): File? {
    if (filesDir == null || transactionId <= 0L) return null
    return File(filesDir, "receipts/receipt_${transactionId}.jpg")
}

fun inferLocalSourceKind(tx: TransactionUi): HomeSourceKind {
    if (!tx.hasImage) return HomeSourceKind.MANUAL
    val key = tx.idempotencyKey.orEmpty().trim().lowercase(Locale.ROOT)
    return if (key.startsWith("product_") || key.startsWith("product:")) {
        HomeSourceKind.PRODUCT_PHOTO
    } else {
        HomeSourceKind.RECEIPT
    }
}

fun inferRemoteSourceKind(sourceType: String?): HomeSourceKind = when (sourceType?.uppercase(Locale.ROOT)) {
    "PRODUCT_SCAN", "BARCODE_SCAN" -> HomeSourceKind.PRODUCT_PHOTO
    "RECEIPT_SCAN", "BASKET_SCAN" -> HomeSourceKind.RECEIPT
    else -> HomeSourceKind.MANUAL
}

fun resolveLocalCaptureGroupKey(tx: TransactionUi, resolvedPath: String?): String {
    val key = tx.idempotencyKey?.trim().orEmpty()
    if (key.startsWith("capture:", ignoreCase = true) ||
        key.startsWith("receipt_group:", ignoreCase = true) ||
        key.startsWith("product_group:", ignoreCase = true)
    ) {
        val parts = key.split(":")
        if (parts.size >= 2 && parts[1].isNotBlank()) {
            return "${parts[0].lowercase(Locale.ROOT)}:${parts[1]}"
        }
    }
    if (!resolvedPath.isNullOrBlank()) {
        return "path:$resolvedPath"
    }
    return "tx:${tx.id}"
}

fun formatCompactChartAmount(amount: Long): String {
    if (amount <= 0L) return ""
    return when {
        amount >= 1_000_000_000L -> {
            val valStr = BigDecimal.valueOf(amount)
                .divide(BigDecimal.valueOf(1_000_000_000L), 1, RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString()
            "${valStr}B"
        }
        amount >= 1_000_000L -> {
            val valStr = BigDecimal.valueOf(amount)
                .divide(BigDecimal.valueOf(1_000_000L), 1, RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString()
            "${valStr}M"
        }
        amount >= 1_000L -> "${amount / 1_000L}K"
        else -> "${amount}đ"
    }
}

fun formatRecentDateTimeLabel(
    date: LocalDate?,
    rawTime: String,
    referenceDate: LocalDate
): String {
    val cleanTime = rawTime.trim().take(5)
    if (date == null) return cleanTime
    return when (date) {
        referenceDate -> if (cleanTime.isNotEmpty()) "Hôm nay, $cleanTime" else "Hôm nay"
        referenceDate.minusDays(1) -> if (cleanTime.isNotEmpty()) "Hôm qua, $cleanTime" else "Hôm qua"
        else -> date.format(DAY_MONTH_FORMATTER)
    }
}

private fun BigDecimal.toSafeLongExactOrRounded(): Long? {
    return try {
        val scaled = this.setScale(0, RoundingMode.HALF_UP)
        if (scaled < BigDecimal.ZERO || scaled > BigDecimal.valueOf(Long.MAX_VALUE)) {
            null
        } else {
            scaled.longValueExact()
        }
    } catch (_: ArithmeticException) {
        null
    }
}

private fun BudgetEvaluation.toHomeBudgetUi(
    isLoading: Boolean,
    errorMessage: String? = null
): HomeBudgetSummaryUi = HomeBudgetSummaryUi(
    isSet = true,
    isLoading = isLoading,
    isAvailable = isAvailable,
    limit = limit,
    spent = spent,
    remaining = remaining,
    overspentAmount = overspentAmount,
    progressFraction = progressFraction,
    usagePercent = usagePercent,
    isNearLimit = isNearLimit,
    isOverspent = isOverspent,
    errorMessage = errorMessage
)

fun buildLocalHomeOverview(
    transactions: List<TransactionUi>,
    transactionsLoading: Boolean,
    transactionsError: String?,
    financeState: FinanceState,
    financeLoading: Boolean,
    financeError: String?,
    selectedMonth: YearMonth
): HomeMonthlyOverviewUi = buildLocalHomeOverview(
    transactions = transactions,
    transactionsLoading = transactionsLoading,
    transactionsError = transactionsError,
    financeState = financeState,
    financeLoading = financeLoading,
    financeError = financeError,
    selectedRange = HomeOverviewRange.forMonth(selectedMonth)
)

fun buildLocalHomeOverview(
    transactions: List<TransactionUi>,
    transactionsLoading: Boolean,
    transactionsError: String?,
    financeState: FinanceState,
    financeLoading: Boolean,
    financeError: String?,
    selectedRange: HomeOverviewRange
): HomeMonthlyOverviewUi {
    val txReady = !transactionsLoading && transactionsError == null
    val financeReady = !financeLoading && financeError == null
    val isLoading = transactionsLoading || financeLoading
    val budgetMonth = selectedRange.fullMonthOrNull ?: YearMonth.from(selectedRange.endInclusive)

    val range = selectedRange.toDateRange()
    val summary = if (txReady) {
        summarizeSpending(transactions, range)
    } else {
        com.moneylens.app.data.SpendingSummary(0L, 0L, emptyMap(), emptyMap(), 0, hasOverflow = false)
    }

    val overallBudget = if (financeReady) financeState.overallBudget(budgetMonth) else null
    val budgetUi = when {
        isLoading -> HomeBudgetSummaryUi(
            isSet = overallBudget != null,
            isLoading = true,
            isAvailable = false,
            limit = overallBudget?.limit,
            spent = null,
            remaining = null,
            overspentAmount = null,
            progressFraction = 0f,
            usagePercent = 0,
            isNearLimit = false,
            isOverspent = false,
            errorMessage = null
        )
        !financeReady || !txReady -> HomeBudgetSummaryUi(
            isSet = overallBudget != null,
            isLoading = false,
            isAvailable = false,
            limit = overallBudget?.limit,
            spent = null,
            remaining = null,
            overspentAmount = null,
            progressFraction = 0f,
            usagePercent = 0,
            isNearLimit = false,
            isOverspent = false,
            errorMessage = financeError ?: transactionsError
        )
        overallBudget == null -> HomeBudgetSummaryUi(
            isSet = false,
            isLoading = false,
            isAvailable = true,
            limit = null,
            spent = summary.expense,
            remaining = null,
            overspentAmount = null,
            progressFraction = 0f,
            usagePercent = 0,
            isNearLimit = false,
            isOverspent = false,
            errorMessage = null
        )
        else -> {
            val eval = evaluateBudget(
                limit = overallBudget.limit,
                spent = if (summary.hasOverflow) null else summary.expense,
                hasOverflow = summary.hasOverflow
            )
            eval.toHomeBudgetUi(isLoading = false)
        }
    }

    return HomeMonthlyOverviewUi(
        yearMonth = budgetMonth,
        isLoading = isLoading,
        isAvailable = txReady && !summary.hasOverflow,
        hasOverflow = summary.hasOverflow,
        incomeTotal = summary.income,
        expenseTotal = summary.expense,
        invalidDateCount = summary.invalidDateCount,
        errorMessage = transactionsError ?: financeError,
        budget = budgetUi,
        range = selectedRange
    )
}

fun buildRemoteHomeOverview(
    transactions: List<RemoteTransaction>,
    transactionsLoading: Boolean,
    transactionsError: String?,
    budgetSummary: RemoteMonthlyBudgetSummary?,
    budgetLoading: Boolean,
    budgetError: String?,
    selectedMonth: YearMonth
): HomeMonthlyOverviewUi = buildRemoteHomeOverview(
    transactions = transactions,
    transactionsLoading = transactionsLoading,
    transactionsError = transactionsError,
    budgetSummary = budgetSummary,
    budgetLoading = budgetLoading,
    budgetError = budgetError,
    selectedRange = HomeOverviewRange.forMonth(selectedMonth)
)

fun buildRemoteHomeOverview(
    transactions: List<RemoteTransaction>,
    transactionsLoading: Boolean,
    transactionsError: String?,
    budgetSummary: RemoteMonthlyBudgetSummary?,
    budgetLoading: Boolean,
    budgetError: String?,
    selectedRange: HomeOverviewRange
): HomeMonthlyOverviewUi {
    val txReady = !transactionsLoading && transactionsError == null
    val fullMonth = selectedRange.fullMonthOrNull
    val budgetMonth = fullMonth ?: YearMonth.from(selectedRange.endInclusive)
    val range = selectedRange.toDateRange()

    var incomeTotal = 0L
    var expenseTotal = 0L
    var overflow = false

    if (txReady) {
        for (tx in transactions) {
            val date = tx.transactionDate.toLocalDate()
            if (date !in range) continue
            val amountLong = tx.amount.toSafeLongExactOrRounded()
            if (amountLong == null) {
                overflow = true
                continue
            }
            when (tx.transactionType.uppercase(Locale.ROOT)) {
                "INCOME" -> {
                    val next = safeAddLong(incomeTotal, amountLong)
                    if (next == null) overflow = true else incomeTotal = next
                }
                "EXPENSE" -> {
                    val next = safeAddLong(expenseTotal, amountLong)
                    if (next == null) overflow = true else expenseTotal = next
                }
            }
        }
    }

    val matchingSummary = budgetSummary?.takeIf { it.month == budgetMonth.toString() }
    val remoteOverall = matchingSummary?.overallBudget

    val budgetUi = when {
        budgetLoading -> HomeBudgetSummaryUi(
            isSet = remoteOverall != null,
            isLoading = true,
            isAvailable = false,
            limit = remoteOverall?.limitAmount,
            spent = null,
            remaining = null,
            overspentAmount = null,
            progressFraction = 0f,
            usagePercent = 0,
            isNearLimit = false,
            isOverspent = false,
            errorMessage = null
        )
        budgetError != null -> HomeBudgetSummaryUi(
            isSet = false,
            isLoading = false,
            isAvailable = false,
            limit = null,
            spent = null,
            remaining = null,
            overspentAmount = null,
            progressFraction = 0f,
            usagePercent = 0,
            isNearLimit = false,
            isOverspent = false,
            errorMessage = budgetError
        )
        matchingSummary == null -> HomeBudgetSummaryUi(
            isSet = false,
            isLoading = false,
            isAvailable = txReady && !overflow,
            limit = null,
            spent = expenseTotal,
            remaining = null,
            overspentAmount = null,
            progressFraction = 0f,
            usagePercent = 0,
            isNearLimit = false,
            isOverspent = false,
            errorMessage = null
        )
        remoteOverall == null -> HomeBudgetSummaryUi(
            isSet = false,
            isLoading = false,
            isAvailable = true,
            limit = null,
            spent = if (fullMonth != null) (matchingSummary.totalExpense ?: expenseTotal) else expenseTotal,
            remaining = null,
            overspentAmount = null,
            progressFraction = 0f,
            usagePercent = 0,
            isNearLimit = false,
            isOverspent = false,
            errorMessage = null
        )
        remoteOverall.calculationStatus != RemoteBudgetCalculationStatus.AVAILABLE -> HomeBudgetSummaryUi(
            isSet = true,
            isLoading = false,
            isAvailable = false,
            limit = remoteOverall.limitAmount,
            spent = remoteOverall.spentAmount,
            remaining = null,
            overspentAmount = null,
            progressFraction = 0f,
            usagePercent = 0,
            isNearLimit = false,
            isOverspent = false,
            errorMessage = remoteOverall.calculationMessage ?: "Không thể đối chiếu ngân sách"
        )
        else -> {
            val limit = remoteOverall.limitAmount
            val spent = if (fullMonth != null) {
                remoteOverall.spentAmount ?: expenseTotal
            } else {
                expenseTotal
            }
            val eval = evaluateBudget(limit = limit, spent = spent, hasOverflow = false)
            eval.toHomeBudgetUi(isLoading = false)
        }
    }

    val effectiveExpense = if (fullMonth != null) {
        matchingSummary?.takeIf {
            it.overallSpendingStatus == RemoteBudgetCalculationStatus.AVAILABLE && it.totalExpense != null
        }?.totalExpense ?: expenseTotal
    } else {
        expenseTotal
    }

    return HomeMonthlyOverviewUi(
        yearMonth = budgetMonth,
        isLoading = transactionsLoading || budgetLoading,
        isAvailable = txReady && !overflow,
        hasOverflow = overflow,
        incomeTotal = if (overflow) 0L else incomeTotal,
        expenseTotal = if (overflow) 0L else effectiveExpense,
        invalidDateCount = 0,
        errorMessage = transactionsError ?: budgetError,
        budget = budgetUi,
        range = selectedRange
    )
}

fun buildLocalHomeWeeklySnapshot(
    transactions: List<TransactionUi>,
    transactionsLoading: Boolean,
    transactionsError: String?,
    financeState: FinanceState,
    filesDir: File?,
    referenceDate: LocalDate = LocalDate.now(),
    photoFileResolver: (TransactionUi) -> File? = { tx -> resolveLocalReceiptFile(filesDir, tx.id) }
): HomeWeeklySnapshot {
    val monday = referenceDate.minusDays((referenceDate.dayOfWeek.value - 1).toLong())
    val sunday = monday.plusDays(6)
    val weekRange = DateRange(monday, sunday.plusDays(1))
    val txReady = !transactionsLoading && transactionsError == null

    if (!txReady) {
        val emptyDays = (0 until 7).map { offset ->
            val day = monday.plusDays(offset.toLong())
            HomeDaySummary(
                date = day,
                dayShortLabel = if (offset == 6) "CN" else "T${offset + 2}",
                dayDateLabel = day.format(DAY_MONTH_FORMATTER),
                expenseTotal = 0L,
                transactionCount = 0,
                captureCount = 0,
                productCaptureCount = 0,
                receiptCaptureCount = 0,
                captures = emptyList(),
                transactions = emptyList()
            )
        }
        return HomeWeeklySnapshot(
            weekStart = monday,
            weekEndInclusive = sunday,
            isLoading = transactionsLoading,
            isAvailable = false,
            hasOverflow = false,
            weeklyExpenseTotal = 0L,
            weeklyTransactionCount = 0,
            weeklyCaptureCount = 0,
            maxDailyExpense = 0L,
            days = emptyDays,
            captures = emptyList(),
            errorMessage = transactionsError
        )
    }

    val weekSummary = summarizeSpending(transactions, weekRange)
    val categories = financeState.allCategories(transactions)
    val sortedWeekTxs = sortTransactionsNewestFirst(
        transactions.filter { tx -> tx.localDate()?.let { it in weekRange } == true }
    )

    val allWeekCaptures = linkedMapOf<String, HomeCaptureItem>()
    val perDayTxs = linkedMapOf<LocalDate, MutableList<HomeRecentTransactionUi>>()
    val perDayCaptures = linkedMapOf<LocalDate, LinkedHashMap<String, HomeCaptureItem>>()

    for (tx in sortedWeekTxs) {
        val date = tx.localDate() ?: continue
        val resolvedFile = if (tx.hasImage) photoFileResolver(tx) else null
        val fileExists = resolvedFile != null && resolvedFile.isFile && resolvedFile.length() > 0L
        val broken = tx.hasImage && !fileExists
        val sourceKind = inferLocalSourceKind(tx)
        val matchedCategory = findLocalCategory(categories, tx)

        val txUi = HomeRecentTransactionUi(
            id = tx.id,
            isRemote = false,
            title = tx.displayTitle(),
            categoryName = tx.category,
            iconKey = matchedCategory?.icon ?: tx.iconKey,
            colorIndex = matchedCategory?.color ?: 0,
            amount = tx.amount,
            type = tx.type,
            date = date,
            timeLabel = tx.time.trim().take(5),
            relativeTimeLabel = formatRecentDateTimeLabel(date, tx.time, referenceDate),
            sourceKind = sourceKind,
            sourceSubtitle = sourceKind.label,
            imagePath = if (fileExists) resolvedFile.absolutePath else null,
            hasPhotoAttachment = tx.hasImage,
            isImageBroken = broken
        )
        perDayTxs.getOrPut(date) { mutableListOf() }.add(txUi)

        if (tx.hasImage) {
            val captureKey = resolveLocalCaptureGroupKey(tx, resolvedFile?.absolutePath)
            val capture = HomeCaptureItem(
                captureKey = captureKey,
                transactionId = tx.id,
                title = tx.displayTitle(),
                date = date,
                timeLabel = tx.time.trim().take(5),
                amount = tx.amount,
                sourceKind = sourceKind,
                filePath = if (fileExists) resolvedFile?.absolutePath else null,
                isFileMissingOrInvalid = broken
            )
            allWeekCaptures.putIfAbsent(captureKey, capture)
            perDayCaptures.getOrPut(date) { linkedMapOf() }.putIfAbsent(captureKey, capture)
        }
    }

    val days = (0 until 7).map { offset ->
        val day = monday.plusDays(offset.toLong())
        val dayTxs = perDayTxs[day].orEmpty()
        val dayCaptures = perDayCaptures[day]?.values?.toList().orEmpty()
        HomeDaySummary(
            date = day,
            dayShortLabel = if (offset == 6) "CN" else "T${offset + 2}",
            dayDateLabel = day.format(DAY_MONTH_FORMATTER),
            expenseTotal = if (weekSummary.hasOverflow) 0L else (weekSummary.dailyExpenses[day] ?: 0L),
            transactionCount = dayTxs.size,
            captureCount = dayCaptures.size,
            productCaptureCount = dayCaptures.count { it.sourceKind == HomeSourceKind.PRODUCT_PHOTO },
            receiptCaptureCount = dayCaptures.count { it.sourceKind == HomeSourceKind.RECEIPT },
            captures = dayCaptures,
            transactions = dayTxs
        )
    }

    val maxDailyExpense = if (weekSummary.hasOverflow) 0L else (days.maxOfOrNull { it.expenseTotal } ?: 0L)

    return HomeWeeklySnapshot(
        weekStart = monday,
        weekEndInclusive = sunday,
        isLoading = false,
        isAvailable = !weekSummary.hasOverflow,
        hasOverflow = weekSummary.hasOverflow,
        weeklyExpenseTotal = if (weekSummary.hasOverflow) 0L else weekSummary.expense,
        weeklyTransactionCount = sortedWeekTxs.size,
        weeklyCaptureCount = allWeekCaptures.size,
        maxDailyExpense = maxDailyExpense,
        days = days,
        captures = allWeekCaptures.values.toList()
    )
}

fun buildRemoteHomeWeeklySnapshot(
    transactions: List<RemoteTransaction>,
    transactionsLoading: Boolean,
    transactionsError: String?,
    categories: List<RemoteFinanceCategory>,
    referenceDate: LocalDate = LocalDate.now(),
    remoteMediaByTxId: Map<Long, TransactionMediaRecord> = emptyMap()
): HomeWeeklySnapshot {
    val monday = referenceDate.minusDays((referenceDate.dayOfWeek.value - 1).toLong())
    val sunday = monday.plusDays(6)
    val weekRange = DateRange(monday, sunday.plusDays(1))
    val txReady = !transactionsLoading && transactionsError == null

    if (!txReady) {
        val emptyDays = (0 until 7).map { offset ->
            val day = monday.plusDays(offset.toLong())
            HomeDaySummary(
                date = day,
                dayShortLabel = if (offset == 6) "CN" else "T${offset + 2}",
                dayDateLabel = day.format(DAY_MONTH_FORMATTER),
                expenseTotal = 0L,
                transactionCount = 0,
                captureCount = 0,
                productCaptureCount = 0,
                receiptCaptureCount = 0,
                captures = emptyList(),
                transactions = emptyList()
            )
        }
        return HomeWeeklySnapshot(
            weekStart = monday,
            weekEndInclusive = sunday,
            isLoading = transactionsLoading,
            isAvailable = false,
            hasOverflow = false,
            weeklyExpenseTotal = 0L,
            weeklyTransactionCount = 0,
            weeklyCaptureCount = 0,
            maxDailyExpense = 0L,
            days = emptyDays,
            captures = emptyList(),
            errorMessage = transactionsError
        )
    }

    val categoryById = categories.associateBy { it.categoryId }
    val sortedWeekTxs = transactions
        .filter { it.transactionDate.toLocalDate() in weekRange }
        .sortedWith(compareByDescending<RemoteTransaction> { it.transactionDate }.thenByDescending { it.transactionId })

    var weeklyExpense = 0L
    var overflow = false
    val dailyExpenses = linkedMapOf<LocalDate, Long>()
    val perDayTxs = linkedMapOf<LocalDate, MutableList<HomeRecentTransactionUi>>()
    val perDayCaptures = linkedMapOf<LocalDate, LinkedHashMap<String, HomeCaptureItem>>()
    val allWeekCaptures = linkedMapOf<String, HomeCaptureItem>()
    val perDayScanCounts = linkedMapOf<LocalDate, Pair<Int, Int>>() // product to receipt
    var weeklyScanCount = 0

    for (tx in sortedWeekTxs) {
        val date = tx.transactionDate.toLocalDate()
        val timeText = tx.transactionDate.toLocalTime().format(TIME_FORMATTER)
        val amountLong = tx.amount.toSafeLongExactOrRounded()
        if (amountLong == null) {
            overflow = true
            continue
        }
        val isIncome = tx.transactionType.equals("INCOME", ignoreCase = true)
        val type = if (isIncome) TransactionTypeUi.INCOME else TransactionTypeUi.EXPENSE
        if (!isIncome) {
            val nextWeek = safeAddLong(weeklyExpense, amountLong)
            if (nextWeek == null) overflow = true else weeklyExpense = nextWeek
            val nextDay = safeAddLong(dailyExpenses[date] ?: 0L, amountLong)
            if (nextDay == null) overflow = true else dailyExpenses[date] = nextDay
        }
        val sourceKind = inferRemoteSourceKind(tx.sourceType)
        if (sourceKind != HomeSourceKind.MANUAL) {
            weeklyScanCount++
            val (p, r) = perDayScanCounts[date] ?: (0 to 0)
            perDayScanCounts[date] = if (sourceKind == HomeSourceKind.PRODUCT_PHOTO) (p + 1) to r else p to (r + 1)
        }
        val media = remoteMediaByTxId[tx.transactionId]
        val thumbPath = media?.preferredThumbnailPath
        val hasPhoto = media != null
        val broken = media != null && thumbPath == null
        val cat = tx.categoryId?.let { categoryById[it] }
        val resolvedTitle = tx.title.ifBlank { cat?.name ?: "Giao dịch" }

        perDayTxs.getOrPut(date) { mutableListOf() }.add(
            HomeRecentTransactionUi(
                id = tx.transactionId,
                isRemote = true,
                title = resolvedTitle,
                categoryName = cat?.name ?: "Chung",
                iconKey = cat?.iconKey ?: if (isIncome) "wallet" else "other",
                colorIndex = ((tx.categoryId ?: 0L) % 5L).toInt().coerceIn(0, 4),
                amount = amountLong,
                type = type,
                date = date,
                timeLabel = timeText,
                relativeTimeLabel = formatRecentDateTimeLabel(date, timeText, referenceDate),
                sourceKind = sourceKind,
                sourceSubtitle = sourceKind.label,
                imagePath = thumbPath,
                hasPhotoAttachment = hasPhoto,
                isImageBroken = broken
            )
        )

        if (media != null) {
            val captureKey = "remote:${tx.transactionId}:${media.clientUuid ?: media.snapId ?: "media"}"
            val capture = HomeCaptureItem(
                captureKey = captureKey,
                transactionId = tx.transactionId,
                title = resolvedTitle,
                date = date,
                timeLabel = timeText,
                amount = amountLong,
                sourceKind = sourceKind,
                filePath = thumbPath,
                isFileMissingOrInvalid = broken
            )
            allWeekCaptures.putIfAbsent(captureKey, capture)
            perDayCaptures.getOrPut(date) { linkedMapOf() }.putIfAbsent(captureKey, capture)
        }
    }

    val days = (0 until 7).map { offset ->
        val day = monday.plusDays(offset.toLong())
        val dayTxs = perDayTxs[day].orEmpty()
        val dayCaptures = perDayCaptures[day]?.values?.toList().orEmpty()
        val (prodCount, rcptCount) = perDayScanCounts[day] ?: (0 to 0)
        HomeDaySummary(
            date = day,
            dayShortLabel = if (offset == 6) "CN" else "T${offset + 2}",
            dayDateLabel = day.format(DAY_MONTH_FORMATTER),
            expenseTotal = if (overflow) 0L else (dailyExpenses[day] ?: 0L),
            transactionCount = dayTxs.size,
            captureCount = maxOf(prodCount + rcptCount, dayCaptures.size),
            productCaptureCount = prodCount,
            receiptCaptureCount = rcptCount,
            captures = dayCaptures,
            transactions = dayTxs
        )
    }

    val maxDailyExpense = if (overflow) 0L else (days.maxOfOrNull { it.expenseTotal } ?: 0L)

    return HomeWeeklySnapshot(
        weekStart = monday,
        weekEndInclusive = sunday,
        isLoading = false,
        isAvailable = !overflow,
        hasOverflow = overflow,
        weeklyExpenseTotal = if (overflow) 0L else weeklyExpense,
        weeklyTransactionCount = sortedWeekTxs.size,
        weeklyCaptureCount = maxOf(weeklyScanCount, allWeekCaptures.size),
        maxDailyExpense = maxDailyExpense,
        days = days,
        captures = allWeekCaptures.values.toList()
    )
}

fun buildLocalRecentTransactions(
    transactions: List<TransactionUi>,
    financeState: FinanceState,
    filesDir: File?,
    referenceDate: LocalDate = LocalDate.now(),
    limit: Int = 5,
    photoFileResolver: (TransactionUi) -> File? = { tx -> resolveLocalReceiptFile(filesDir, tx.id) }
): List<HomeRecentTransactionUi> {
    val categories = financeState.allCategories(transactions)
    return sortTransactionsNewestFirst(transactions)
        .take(limit)
        .map { tx ->
            val date = tx.localDate()
            val resolvedFile = if (tx.hasImage) photoFileResolver(tx) else null
            val fileExists = resolvedFile != null && resolvedFile.isFile && resolvedFile.length() > 0L
            val sourceKind = inferLocalSourceKind(tx)
            val matchedCategory = findLocalCategory(categories, tx)
            HomeRecentTransactionUi(
                id = tx.id,
                isRemote = false,
                title = tx.displayTitle(),
                categoryName = tx.category,
                iconKey = matchedCategory?.icon ?: tx.iconKey,
                colorIndex = matchedCategory?.color ?: 0,
                amount = tx.amount,
                type = tx.type,
                date = date,
                timeLabel = tx.time.trim().take(5),
                relativeTimeLabel = formatRecentDateTimeLabel(date, tx.time, referenceDate),
                sourceKind = sourceKind,
                sourceSubtitle = sourceKind.label,
                imagePath = if (fileExists) resolvedFile.absolutePath else null,
                hasPhotoAttachment = tx.hasImage,
                isImageBroken = tx.hasImage && !fileExists
            )
        }
}

fun buildRemoteRecentTransactions(
    transactions: List<RemoteTransaction>,
    categories: List<RemoteFinanceCategory>,
    referenceDate: LocalDate = LocalDate.now(),
    limit: Int = 5,
    remoteMediaByTxId: Map<Long, TransactionMediaRecord> = emptyMap()
): List<HomeRecentTransactionUi> {
    val categoryById = categories.associateBy { it.categoryId }
    return transactions
        .sortedWith(compareByDescending<RemoteTransaction> { it.transactionDate }.thenByDescending { it.transactionId })
        .take(limit)
        .mapNotNull { tx ->
            val amountLong = tx.amount.toSafeLongExactOrRounded() ?: return@mapNotNull null
            val isIncome = tx.transactionType.equals("INCOME", ignoreCase = true)
            val date = tx.transactionDate.toLocalDate()
            val timeText = tx.transactionDate.toLocalTime().format(TIME_FORMATTER)
            val sourceKind = inferRemoteSourceKind(tx.sourceType)
            val cat = tx.categoryId?.let { categoryById[it] }
            val media = remoteMediaByTxId[tx.transactionId]
            val thumbPath = media?.preferredThumbnailPath
            HomeRecentTransactionUi(
                id = tx.transactionId,
                isRemote = true,
                title = tx.title.ifBlank { cat?.name ?: "Giao dịch" },
                categoryName = cat?.name ?: "Chung",
                iconKey = cat?.iconKey ?: if (isIncome) "wallet" else "other",
                colorIndex = ((tx.categoryId ?: 0L) % 5L).toInt().coerceIn(0, 4),
                amount = amountLong,
                type = if (isIncome) TransactionTypeUi.INCOME else TransactionTypeUi.EXPENSE,
                date = date,
                timeLabel = timeText,
                relativeTimeLabel = formatRecentDateTimeLabel(date, timeText, referenceDate),
                sourceKind = sourceKind,
                sourceSubtitle = sourceKind.label,
                imagePath = thumbPath,
                hasPhotoAttachment = media != null,
                isImageBroken = media != null && thumbPath == null
            )
        }
}

private fun findLocalCategory(
    categories: List<FinanceCategory>,
    tx: TransactionUi
): FinanceCategory? = categories.firstOrNull {
    it.type == tx.type && it.name.equals(tx.category, ignoreCase = true)
} ?: categories.firstOrNull { it.name.equals(tx.category, ignoreCase = true) }

fun formatDayCardCaptureBreakdown(day: HomeDaySummary): String? {
    if (day.captureCount <= 0) return null
    val parts = buildList {
        if (day.productCaptureCount > 0) add("${day.productCaptureCount} sản phẩm")
        if (day.receiptCaptureCount > 0) add("${day.receiptCaptureCount} hóa đơn")
    }
    return parts.joinToString(" • ").ifBlank { null }
}

fun formatSignedMoney(amount: Long, type: TransactionTypeUi): String {
    val prefix = if (type == TransactionTypeUi.INCOME) "+" else "-"
    return prefix + money(amount)
}
