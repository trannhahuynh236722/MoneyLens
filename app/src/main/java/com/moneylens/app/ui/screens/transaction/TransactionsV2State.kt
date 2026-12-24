package com.moneylens.app.ui.screens.transaction

import com.moneylens.app.data.DateRange
import com.moneylens.app.data.FinanceCategory
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.RemoteFinanceCategory
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.data.ReportingPeriod
import com.moneylens.app.data.allCategories
import com.moneylens.app.data.localDate
import com.moneylens.app.data.reportingRange
import com.moneylens.app.data.safeAddLong
import com.moneylens.app.data.smartsnap.TransactionMediaRecord
import com.moneylens.app.ui.screens.home.HomeSourceKind
import com.moneylens.app.ui.screens.home.inferLocalSourceKind
import com.moneylens.app.ui.screens.home.inferRemoteSourceKind
import com.moneylens.app.ui.screens.home.resolveLocalCaptureGroupKey
import com.moneylens.app.ui.screens.home.resolveLocalReceiptFile
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class TransactionDisplayMode(val label: String) {
    GALLERY("Thư viện ảnh"),
    LIST("Danh sách")
}

enum class TransactionSourceFilter(val label: String) {
    ALL("Tất cả"),
    PRODUCT("Sản phẩm"),
    RECEIPT("Hóa đơn")
}

data class TransactionCardUi(
    val id: Long,
    val isRemote: Boolean,
    val title: String,
    val merchant: String?,
    val categoryName: String,
    val iconKey: String,
    val colorIndex: Int,
    val amount: Long,
    val type: TransactionTypeUi,
    val date: LocalDate?,
    val dateLabel: String,
    val timeLabel: String,
    val parsedTime: LocalTime?,
    val sourceKind: HomeSourceKind,
    val imagePath: String?,
    val hasPhotoAttachment: Boolean,
    val isImageBroken: Boolean,
    val note: String?,
    val captureGroupKey: String,
    val sourceTypeRaw: String? = null
)

data class TransactionsSummaryUi(
    val selectedMonth: YearMonth?,
    val scopeLabel: String,
    val monthlyExpenseTotal: Long,
    val monthlyIncomeTotal: Long,
    val monthlyHasOverflow: Boolean,
    val monthlyTransactionCount: Int,
    val monthlyCaptureCount: Int,
    val filteredExpenseTotal: Long,
    val filteredIncomeTotal: Long,
    val filteredTransactionCount: Int,
    val filteredCaptureCount: Int,
    val totalSourceTransactionCount: Int,
    val hasPhotoItemsInScope: Boolean
)

data class TransactionDayGroupUi(
    val groupKey: String,
    val date: LocalDate?,
    val headerLabel: String,
    val dateSubLabel: String?,
    val filteredExpenseTotal: Long,
    val filteredIncomeTotal: Long,
    val items: List<TransactionCardUi>
)

data class TransactionsV2UiResult(
    val summary: TransactionsSummaryUi,
    val filteredCards: List<TransactionCardUi>,
    val dayGroups: List<TransactionDayGroupUi>,
    val availableMonths: List<YearMonth>,
    val categoryOptions: List<String>
)

private val TX_DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val TX_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")
private val TX_TIME_H_MM = DateTimeFormatter.ofPattern("H:mm")
private val TX_TIME_H_MM_SS = DateTimeFormatter.ofPattern("H:mm:ss")

private fun parseTimeFlexible(raw: String): LocalTime? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    return runCatching { LocalTime.parse(trimmed, TX_TIME_H_MM) }.getOrNull()
        ?: runCatching { LocalTime.parse(trimmed, TX_TIME_H_MM_SS) }.getOrNull()
}

private fun BigDecimal.toSafeLongExactOrNull(): Long? {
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

private fun categoryTileIndex(iconKey: String, fallback: Int): Int = when (iconKey.lowercase(Locale.ROOT)) {
    "food", "restaurant" -> 0
    "car", "transport" -> 1
    "bag", "shopping" -> 2
    "game", "study", "entertainment" -> 3
    "wallet", "income" -> 4
    else -> fallback.coerceIn(0, 4)
}

fun mapLocalTransactionsToCards(
    transactions: List<TransactionUi>,
    financeState: FinanceState,
    filesDir: File?,
    photoFileResolver: (TransactionUi) -> File? = { tx -> resolveLocalReceiptFile(filesDir, tx.id) }
): List<TransactionCardUi> {
    val categories = financeState.allCategories(transactions)
    return transactions.map { tx ->
        val date = tx.localDate()
        val resolvedFile = if (tx.hasImage) photoFileResolver(tx) else null
        val fileExists = resolvedFile != null && resolvedFile.isFile && resolvedFile.length() > 0L
        val broken = tx.hasImage && !fileExists
        val sourceKind = inferLocalSourceKind(tx)
        val matchedCat = findLocalCategory(categories, tx)
        val effectiveIcon = matchedCat?.icon ?: tx.iconKey
        TransactionCardUi(
            id = tx.id,
            isRemote = false,
            title = tx.displayTitle(),
            merchant = tx.merchant?.trim()?.takeIf { it.isNotEmpty() },
            categoryName = tx.category.ifBlank { "Khác" },
            iconKey = effectiveIcon,
            colorIndex = matchedCat?.color?.rem(5) ?: categoryTileIndex(effectiveIcon, 0),
            amount = tx.amount.coerceAtLeast(0L),
            type = tx.type,
            date = date,
            dateLabel = date?.format(TX_DATE_FORMAT) ?: tx.dateLabel,
            timeLabel = tx.time.trim().take(5),
            parsedTime = parseTimeFlexible(tx.time),
            sourceKind = sourceKind,
            imagePath = if (fileExists) resolvedFile.absolutePath else null,
            hasPhotoAttachment = tx.hasImage,
            isImageBroken = broken,
            note = tx.note?.trim()?.takeIf { it.isNotEmpty() },
            captureGroupKey = resolveLocalCaptureGroupKey(tx, resolvedFile?.absolutePath)
        )
    }
}

fun mapRemoteTransactionsToCards(
    transactions: List<RemoteTransaction>,
    categories: List<RemoteFinanceCategory>,
    remoteMediaByTxId: Map<Long, TransactionMediaRecord> = emptyMap()
): List<TransactionCardUi> {
    val categoryById = categories.associateBy { it.categoryId }
    return transactions.mapNotNull { tx ->
        val typeUpper = tx.transactionType.uppercase(Locale.ROOT)
        // Strictly ignore transfer/non-income-expense types if ever returned
        if (typeUpper != "INCOME" && typeUpper != "EXPENSE") return@mapNotNull null

        val amountLong = tx.amount.toSafeLongExactOrNull() ?: return@mapNotNull null
        val isIncome = typeUpper == "INCOME"
        val date = tx.transactionDate.toLocalDate()
        val time = tx.transactionDate.toLocalTime()
        val cat = tx.categoryId?.let { categoryById[it] }
        val iconKey = cat?.iconKey ?: if (isIncome) "wallet" else "other"
        val sourceKind = inferRemoteSourceKind(tx.sourceType)
        val categoryLabel = cat?.name ?: if (tx.categoryId != null) "Danh mục #${tx.categoryId}" else "Chung"
        val media = remoteMediaByTxId[tx.transactionId]
        val thumbPath = media?.preferredThumbnailPath
        val hasPhoto = media != null
        val broken = media != null && thumbPath == null
        val captureKey = if (media != null) {
            "remote:${tx.transactionId}:${media.clientUuid ?: media.snapId ?: "media"}"
        } else {
            "remote:${tx.transactionId}"
        }

        TransactionCardUi(
            id = tx.transactionId,
            isRemote = true,
            title = tx.title.trim().ifBlank { categoryLabel },
            merchant = tx.merchantName?.trim()?.takeIf { it.isNotEmpty() },
            categoryName = categoryLabel,
            iconKey = iconKey,
            colorIndex = categoryTileIndex(iconKey, ((tx.categoryId ?: 0L) % 5L).toInt()),
            amount = amountLong,
            type = if (isIncome) TransactionTypeUi.INCOME else TransactionTypeUi.EXPENSE,
            date = date,
            dateLabel = date.format(TX_DATE_FORMAT),
            timeLabel = time.format(TX_TIME_FORMAT),
            parsedTime = time,
            sourceKind = sourceKind,
            imagePath = thumbPath,
            hasPhotoAttachment = hasPhoto,
            isImageBroken = broken,
            note = tx.note?.trim()?.takeIf { it.isNotEmpty() },
            captureGroupKey = captureKey,
            sourceTypeRaw = tx.sourceType
        )
    }
}

private fun findLocalCategory(
    categories: List<FinanceCategory>,
    tx: TransactionUi
): FinanceCategory? = categories.firstOrNull {
    it.type == tx.type && it.name.equals(tx.category, ignoreCase = true)
} ?: categories.firstOrNull { it.name.equals(tx.category, ignoreCase = true) }

fun matchesCardSearch(card: TransactionCardUi, rawQuery: String): Boolean {
    val trimmed = rawQuery.trim()
    if (trimmed.isEmpty()) return true
    val normalizedQuery = normalizeSearchText(trimmed)
    if (normalizedQuery.isEmpty()) return true

    val textMatch = listOfNotNull(
        card.title,
        card.categoryName,
        card.merchant,
        card.note
    ).any { field -> normalizeSearchText(field).contains(normalizedQuery) }
    if (textMatch) return true

    val isNumericQuery = trimmed.all {
        it.isDigit() || it == '.' || it == ',' || it == 'đ' || it == '₫' || it.isWhitespace()
    }
    if (isNumericQuery) {
        val digits = trimmed.filter(Char::isDigit)
        if (digits.isNotEmpty() && card.amount.toString().contains(digits)) {
            return true
        }
    }
    return false
}

private val CARD_NEWEST_COMPARATOR = Comparator<TransactionCardUi> { a, b ->
    val dateA = a.date
    val dateB = b.date
    when {
        dateA != null && dateB == null -> return@Comparator -1
        dateA == null && dateB != null -> return@Comparator 1
        dateA != null && dateB != null && dateA != dateB -> return@Comparator dateB.compareTo(dateA)
    }
    val timeA = a.parsedTime
    val timeB = b.parsedTime
    when {
        timeA != null && timeB == null -> return@Comparator -1
        timeA == null && timeB != null -> return@Comparator 1
        timeA != null && timeB != null && timeA != timeB -> return@Comparator timeB.compareTo(timeA)
    }
    b.id.compareTo(a.id)
}

private val CARD_OLDEST_COMPARATOR = Comparator<TransactionCardUi> { a, b ->
    val dateA = a.date
    val dateB = b.date
    when {
        dateA != null && dateB == null -> return@Comparator -1
        dateA == null && dateB != null -> return@Comparator 1
        dateA != null && dateB != null && dateA != dateB -> return@Comparator dateA.compareTo(dateB)
    }
    val timeA = a.parsedTime
    val timeB = b.parsedTime
    when {
        timeA != null && timeB == null -> return@Comparator -1
        timeA == null && timeB != null -> return@Comparator 1
        timeA != null && timeB != null && timeA != timeB -> return@Comparator timeA.compareTo(timeB)
    }
    a.id.compareTo(b.id)
}

fun countUniqueCaptures(cards: List<TransactionCardUi>): Int {
    if (cards.isEmpty()) return 0
    return cards
        .asSequence()
        .filter { it.hasPhotoAttachment || it.sourceKind != HomeSourceKind.MANUAL }
        .map { it.captureGroupKey }
        .distinct()
        .count()
}

fun buildTransactionsV2State(
    allCards: List<TransactionCardUi>,
    selectedMonth: YearMonth?,
    periodFilter: TransactionPeriodFilter = TransactionPeriodFilter.ALL,
    query: String = "",
    category: String = "Tất cả",
    sourceFilter: TransactionSourceFilter = TransactionSourceFilter.ALL,
    typeFilter: TransactionTypeFilter = TransactionTypeFilter.ALL,
    sortOption: TransactionSortOption = TransactionSortOption.NEWEST,
    referenceDate: LocalDate = LocalDate.now(),
    extraCategoryOptions: List<String> = emptyList()
): TransactionsV2UiResult {
    // 1. Determine time scope: explicit selectedMonth or periodFilter
    val activeDateRange: DateRange? = when {
        selectedMonth != null -> DateRange(selectedMonth.atDay(1), selectedMonth.atEndOfMonth().plusDays(1))
        periodFilter == TransactionPeriodFilter.MONTH -> reportingRange(referenceDate, ReportingPeriod.MONTH)
        periodFilter == TransactionPeriodFilter.QUARTER -> reportingRange(referenceDate, ReportingPeriod.QUARTER)
        periodFilter == TransactionPeriodFilter.YEAR -> reportingRange(referenceDate, ReportingPeriod.YEAR)
        else -> null
    }

    val scopeLabel = when {
        selectedMonth != null -> "Tháng ${selectedMonth.monthValue}, ${selectedMonth.year}"
        else -> periodFilter.label
    }

    val scopedCards = if (activeDateRange == null) {
        allCards
    } else {
        allCards.filter { it.date != null && it.date in activeDateRange }
    }

    // 2. Compute authoritative monthly/scope summary BEFORE search/chip/category filters
    var scopeIncome = 0L
    var scopeExpense = 0L
    var scopeOverflow = false
    for (card in scopedCards) {
        if (card.type == TransactionTypeUi.INCOME) {
            val next = safeAddLong(scopeIncome, card.amount)
            if (next == null) scopeOverflow = true else scopeIncome = next
        } else {
            val next = safeAddLong(scopeExpense, card.amount)
            if (next == null) scopeOverflow = true else scopeExpense = next
        }
    }

    // 3. Apply search + category + source + type filters
    val filteredUnsorted = scopedCards.filter { card ->
        val matchesSource = when (sourceFilter) {
            TransactionSourceFilter.ALL -> true
            TransactionSourceFilter.PRODUCT -> card.sourceKind == HomeSourceKind.PRODUCT_PHOTO
            TransactionSourceFilter.RECEIPT -> card.sourceKind == HomeSourceKind.RECEIPT
        }
        val matchesType = when (typeFilter) {
            TransactionTypeFilter.ALL -> true
            TransactionTypeFilter.EXPENSE -> card.type == TransactionTypeUi.EXPENSE
            TransactionTypeFilter.INCOME -> card.type == TransactionTypeUi.INCOME
        }
        val matchesCategory = category == "Tất cả" || card.categoryName.equals(category, ignoreCase = true)
        matchesSource && matchesType && matchesCategory && matchesCardSearch(card, query)
    }

    // 4. Apply sort deterministically
    val comparator = when (sortOption) {
        TransactionSortOption.NEWEST -> CARD_NEWEST_COMPARATOR
        TransactionSortOption.OLDEST -> CARD_OLDEST_COMPARATOR
        TransactionSortOption.AMOUNT_ASC -> compareBy<TransactionCardUi> { it.amount }.then(CARD_NEWEST_COMPARATOR)
        TransactionSortOption.AMOUNT_DESC -> compareByDescending<TransactionCardUi> { it.amount }.then(CARD_NEWEST_COMPARATOR)
    }
    val filteredSorted = filteredUnsorted.sortedWith(comparator)

    var filteredIncome = 0L
    var filteredExpense = 0L
    for (card in filteredSorted) {
        if (card.type == TransactionTypeUi.INCOME) {
            filteredIncome = safeAddLong(filteredIncome, card.amount) ?: filteredIncome
        } else {
            filteredExpense = safeAddLong(filteredExpense, card.amount) ?: filteredExpense
        }
    }

    // 5. Group consecutive cards by date so sort order (including AMOUNT_ASC/DESC) is never broken
    val dayGroups = groupCardsConsecutivelyByDate(filteredSorted, referenceDate)

    // 6. Build available month selector options (recent 6 months + all data months, descending)
    val baseMonth = YearMonth.from(referenceDate)
    val availableMonths = buildSet {
        for (offset in 0L..5L) add(baseMonth.minusMonths(offset))
        allCards.mapNotNull { it.date?.let(YearMonth::from) }.forEach { add(it) }
        selectedMonth?.let { add(it) }
    }.sortedDescending()

    val categoryOptions = (extraCategoryOptions + allCards.map { it.categoryName })
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    val summary = TransactionsSummaryUi(
        selectedMonth = selectedMonth,
        scopeLabel = scopeLabel,
        monthlyExpenseTotal = if (scopeOverflow) 0L else scopeExpense,
        monthlyIncomeTotal = if (scopeOverflow) 0L else scopeIncome,
        monthlyHasOverflow = scopeOverflow,
        monthlyTransactionCount = scopedCards.size,
        monthlyCaptureCount = countUniqueCaptures(scopedCards),
        filteredExpenseTotal = filteredExpense,
        filteredIncomeTotal = filteredIncome,
        filteredTransactionCount = filteredSorted.size,
        filteredCaptureCount = countUniqueCaptures(filteredSorted),
        totalSourceTransactionCount = allCards.size,
        hasPhotoItemsInScope = scopedCards.any { it.hasPhotoAttachment || it.sourceKind != HomeSourceKind.MANUAL }
    )

    return TransactionsV2UiResult(
        summary = summary,
        filteredCards = filteredSorted,
        dayGroups = dayGroups,
        availableMonths = availableMonths,
        categoryOptions = categoryOptions
    )
}

private fun groupCardsConsecutivelyByDate(
    cards: List<TransactionCardUi>,
    referenceDate: LocalDate
): List<TransactionDayGroupUi> {
    if (cards.isEmpty()) return emptyList()
    val groups = mutableListOf<TransactionDayGroupUi>()
    var currentDate: LocalDate? = cards.first().date
    var bucket = mutableListOf<TransactionCardUi>()
    var occurrence = 0

    fun flush() {
        if (bucket.isEmpty()) return
        val expenseTotal = bucket
            .asSequence()
            .filter { it.type == TransactionTypeUi.EXPENSE }
            .fold(0L) { acc, card -> safeAddLong(acc, card.amount) ?: acc }
        val incomeTotal = bucket
            .asSequence()
            .filter { it.type == TransactionTypeUi.INCOME }
            .fold(0L) { acc, card -> safeAddLong(acc, card.amount) ?: acc }

        val (headerLabel, subLabel) = formatDayGroupTitle(currentDate, referenceDate)
        val keyBase = currentDate?.toString() ?: "unknown"
        groups.add(
            TransactionDayGroupUi(
                groupKey = "${keyBase}_$occurrence",
                date = currentDate,
                headerLabel = headerLabel,
                dateSubLabel = subLabel,
                filteredExpenseTotal = expenseTotal,
                filteredIncomeTotal = incomeTotal,
                items = bucket.toList()
            )
        )
        occurrence++
        bucket = mutableListOf()
    }

    for (card in cards) {
        if (card.date != currentDate) {
            flush()
            currentDate = card.date
        }
        bucket.add(card)
    }
    flush()
    return groups
}

fun formatDayGroupTitle(date: LocalDate?, referenceDate: LocalDate): Pair<String, String?> {
    if (date == null) return "Ngày khác" to null
    val formatted = date.format(TX_DATE_FORMAT)
    return when (date) {
        referenceDate -> "Hôm nay" to formatted
        referenceDate.minusDays(1) -> "Hôm qua" to formatted
        else -> formatted to null
    }
}
