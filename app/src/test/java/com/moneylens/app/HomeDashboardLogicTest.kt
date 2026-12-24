package com.moneylens.app

import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.MonthlyBudget
import com.moneylens.app.data.RemoteBudgetCalculationStatus
import com.moneylens.app.data.RemoteCategoryOwnership
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteFinanceCategory
import com.moneylens.app.data.RemoteMonthlyBudgetSummary
import com.moneylens.app.data.RemoteOverallBudgetSummary
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.ui.screens.home.HomeOverviewRange
import com.moneylens.app.ui.screens.home.HomePeriodOption
import com.moneylens.app.ui.screens.home.HomeSourceKind
import com.moneylens.app.ui.screens.home.buildLocalHomeOverview
import com.moneylens.app.ui.screens.home.buildLocalHomeWeeklySnapshot
import com.moneylens.app.ui.screens.home.buildLocalRecentTransactions
import com.moneylens.app.ui.screens.home.buildRemoteHomeOverview
import com.moneylens.app.ui.screens.home.buildRemoteHomeWeeklySnapshot
import com.moneylens.app.ui.screens.home.buildRemoteRecentTransactions
import com.moneylens.app.ui.screens.home.formatCompactChartAmount
import com.moneylens.app.ui.screens.home.formatOverviewCardTitle
import com.moneylens.app.ui.screens.home.formatOverviewPillLabel
import com.moneylens.app.ui.screens.home.formatRangePickerSummary
import com.moneylens.app.ui.screens.home.formatRecentDateTimeLabel
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

class HomeDashboardLogicTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun tx(
        id: Long,
        title: String,
        category: String,
        amount: Long,
        type: TransactionTypeUi,
        date: String,
        time: String = "09:00",
        hasImage: Boolean = false,
        idempotencyKey: String? = null
    ) = TransactionUi(
        id = id,
        title = title,
        category = category,
        amount = amount,
        type = type,
        dateLabel = date,
        time = time,
        iconKey = "food",
        hasImage = hasImage,
        idempotencyKey = idempotencyKey
    )

    @Test
    fun localMonthlyOverviewCalculatesIncomeExpenseAndBudgetAccurately() {
        val txs = listOf(
            tx(1, "Lương tháng 12", "Thu nhập", 12_000_000L, TransactionTypeUi.INCOME, "01/12/2026"),
            tx(2, "Ăn sáng", "Ăn uống", 45_000L, TransactionTypeUi.EXPENSE, "02/12/2026"),
            tx(3, "Siêu thị", "Mua sắm", 455_000L, TransactionTypeUi.EXPENSE, "04/12/2026"),
            tx(4, "Tháng trước", "Ăn uống", 900_000L, TransactionTypeUi.EXPENSE, "20/11/2026")
        )
        val finance = FinanceState(
            budgets = listOf(MonthlyBudget("2026-12", null, 2_000_000L))
        )

        val dec = buildLocalHomeOverview(
            transactions = txs,
            transactionsLoading = false,
            transactionsError = null,
            financeState = finance,
            financeLoading = false,
            financeError = null,
            selectedMonth = YearMonth.of(2026, 12)
        )
        assertTrue(dec.isAvailable)
        assertEquals(12_000_000L, dec.incomeTotal)
        assertEquals(500_000L, dec.expenseTotal)
        assertTrue(dec.budget.isSet)
        assertEquals(1_500_000L, dec.budget.remaining)
        assertFalse(dec.budget.isOverspent)
        assertEquals(25, dec.budget.usagePercent)

        val nov = buildLocalHomeOverview(
            transactions = txs,
            transactionsLoading = false,
            transactionsError = null,
            financeState = finance,
            financeLoading = false,
            financeError = null,
            selectedMonth = HomePeriodOption.LAST_MONTH.resolveMonth(LocalDate.of(2026, 12, 4))
        )
        assertEquals(0L, nov.incomeTotal)
        assertEquals(900_000L, nov.expenseTotal)
        assertFalse(nov.budget.isSet)
        assertNull(nov.budget.remaining)
    }

    @Test
    fun localMonthlyOverviewDetectsOverspentBudgetAndOverflow() {
        val txs = listOf(
            tx(1, "Mua laptop", "Mua sắm", 15_000_000L, TransactionTypeUi.EXPENSE, "03/12/2026")
        )
        val finance = FinanceState(
            budgets = listOf(MonthlyBudget("2026-12", null, 10_000_000L))
        )
        val overspent = buildLocalHomeOverview(txs, false, null, finance, false, null, YearMonth.of(2026, 12))
        assertTrue(overspent.budget.isOverspent)
        assertEquals(5_000_000L, overspent.budget.overspentAmount)
        assertEquals(-5_000_000L, overspent.budget.remaining)
        assertEquals(1f, overspent.budget.progressFraction)

        val overflowTxs = listOf(
            tx(1, "A", "Khác", Long.MAX_VALUE, TransactionTypeUi.EXPENSE, "03/12/2026"),
            tx(2, "B", "Khác", 10L, TransactionTypeUi.EXPENSE, "04/12/2026")
        )
        val overflow = buildLocalHomeOverview(overflowTxs, false, null, finance, false, null, YearMonth.of(2026, 12))
        assertTrue(overflow.hasOverflow)
        assertFalse(overflow.isAvailable)
        assertFalse(overflow.budget.isAvailable)
    }

    @Test
    fun weeklySnapshotHandlesCrossMonthAndCrossYearBoundaries() {
        val crossYearTxs = listOf(
            tx(1, "Cuối năm", "Ăn uống", 100_000L, TransactionTypeUi.EXPENSE, "29/12/2025"),
            tx(2, "Giao thừa", "Giải trí", 200_000L, TransactionTypeUi.EXPENSE, "31/12/2025"),
            tx(3, "Đầu năm", "Ăn uống", 300_000L, TransactionTypeUi.EXPENSE, "02/01/2026"),
            tx(4, "Thưởng Tết", "Thu nhập", 5_000_000L, TransactionTypeUi.INCOME, "02/01/2026"),
            tx(5, "Ngoài tuần", "Ăn uống", 999_000L, TransactionTypeUi.EXPENSE, "28/12/2025")
        )

        val snapshot = buildLocalHomeWeeklySnapshot(
            transactions = crossYearTxs,
            transactionsLoading = false,
            transactionsError = null,
            financeState = FinanceState(),
            filesDir = tempFolder.root,
            referenceDate = LocalDate.of(2026, 1, 2)
        )

        assertEquals(LocalDate.of(2025, 12, 29), snapshot.weekStart)
        assertEquals(LocalDate.of(2026, 1, 4), snapshot.weekEndInclusive)
        assertEquals(600_000L, snapshot.weeklyExpenseTotal)
        assertEquals(4, snapshot.weeklyTransactionCount)
        assertEquals(600_000L, snapshot.days.sumOf { it.expenseTotal })
        assertEquals(300_000L, snapshot.maxDailyExpense)
        assertEquals("T2", snapshot.days.first().dayShortLabel)
        assertEquals("29/12", snapshot.days.first().dayDateLabel)
        assertEquals("CN", snapshot.days.last().dayShortLabel)
        assertEquals("04/01", snapshot.days.last().dayDateLabel)
    }

    @Test
    fun weeklySnapshotDeduplicatesSharedCaptureImagesAndDetectsBrokenFiles() {
        val receiptsDir = File(tempFolder.root, "receipts").apply { mkdirs() }
        val sharedReceipt = File(receiptsDir, "receipt_10.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val productPhoto = File(receiptsDir, "receipt_12.jpg").apply { writeBytes(byteArrayOf(4, 5, 6)) }

        val txs = listOf(
            tx(10, "Co.opmart Sữa", "Ăn uống", 50_000L, TransactionTypeUi.EXPENSE, "04/12/2026", "10:00", hasImage = true, idempotencyKey = "capture:coop1:item1"),
            tx(11, "Co.opmart Bánh", "Ăn uống", 80_000L, TransactionTypeUi.EXPENSE, "04/12/2026", "10:00", hasImage = true, idempotencyKey = "capture:coop1:item2"),
            tx(12, "Bánh sừng bò", "Ăn uống", 35_000L, TransactionTypeUi.EXPENSE, "04/12/2026", "08:30", hasImage = true, idempotencyKey = "product_12"),
            tx(13, "Ảnh bị xóa", "Mua sắm", 90_000L, TransactionTypeUi.EXPENSE, "03/12/2026", "15:00", hasImage = true, idempotencyKey = "draft_13"),
            tx(14, "Gửi xe", "Di chuyển", 5_000L, TransactionTypeUi.EXPENSE, "03/12/2026", "16:00", hasImage = false)
        )

        val snapshot = buildLocalHomeWeeklySnapshot(
            transactions = txs,
            transactionsLoading = false,
            transactionsError = null,
            financeState = FinanceState(),
            filesDir = tempFolder.root,
            referenceDate = LocalDate.of(2026, 12, 4),
            photoFileResolver = { item ->
                when (item.id) {
                    10L, 11L -> sharedReceipt
                    12L -> productPhoto
                    13L -> File(receiptsDir, "missing_13.jpg")
                    else -> null
                }
            }
        )

        // 5 transactions total, but only 3 unique captures (coop1 deduplicated + product_12 + missing_13)
        assertEquals(5, snapshot.weeklyTransactionCount)
        assertEquals(3, snapshot.weeklyCaptureCount)
        assertEquals(260_000L, snapshot.weeklyExpenseTotal)

        val dec4 = snapshot.days.first { it.date == LocalDate.of(2026, 12, 4) }
        assertEquals(2, dec4.captureCount)
        assertEquals(1, dec4.productCaptureCount)
        assertEquals(1, dec4.receiptCaptureCount)
        assertEquals(165_000L, dec4.expenseTotal)

        val dec3 = snapshot.days.first { it.date == LocalDate.of(2026, 12, 3) }
        assertEquals(1, dec3.captureCount)
        assertTrue(dec3.captures.single().isFileMissingOrInvalid)

        val recent = buildLocalRecentTransactions(
            transactions = txs,
            financeState = FinanceState(),
            filesDir = tempFolder.root,
            referenceDate = LocalDate.of(2026, 12, 4),
            photoFileResolver = { item ->
                when (item.id) {
                    10L, 11L -> sharedReceipt
                    12L -> productPhoto
                    13L -> File(receiptsDir, "missing_13.jpg")
                    else -> null
                }
            }
        )
        assertEquals(HomeSourceKind.RECEIPT, recent.first { it.id == 10L }.sourceKind)
        assertEquals(HomeSourceKind.PRODUCT_PHOTO, recent.first { it.id == 12L }.sourceKind)
        assertEquals(HomeSourceKind.MANUAL, recent.first { it.id == 14L }.sourceKind)
        assertTrue(recent.first { it.id == 13L }.isImageBroken)
        assertFalse(recent.first { it.id == 14L }.hasPhotoAttachment)
    }

    @Test
    fun remoteMappersSeparateSourceTypesAndRespectSummaryBudgets() {
        val categories = listOf(
            RemoteFinanceCategory(1L, RemoteCategoryOwnership.SYSTEM, true, "Ăn uống", RemoteCategoryType.EXPENSE, "food", "#D9AD91", true, true, false),
            RemoteFinanceCategory(2L, RemoteCategoryOwnership.SYSTEM, true, "Lương", RemoteCategoryType.INCOME, "wallet", "#B5C2AE", false, true, false)
        )
        val remoteTxs = listOf(
            RemoteTransaction(101L, 1L, "EXPENSE", "Cà phê", BigDecimal("45000.00"), null, LocalDateTime.of(2026, 12, 4, 8, 15), null, "PRODUCT_SCAN"),
            RemoteTransaction(102L, 1L, "EXPENSE", "Siêu thị", BigDecimal("255000.00"), "WinMart", LocalDateTime.of(2026, 12, 3, 19, 0), null, "RECEIPT_SCAN"),
            RemoteTransaction(103L, 2L, "INCOME", "Thưởng", BigDecimal("3000000.00"), null, LocalDateTime.of(2026, 12, 1, 10, 0), null, "MANUAL")
        )
        val summary = RemoteMonthlyBudgetSummary(
            month = "2026-12",
            periodStart = LocalDate.of(2026, 12, 1),
            periodEndExclusive = LocalDate.of(2026, 12, 31).plusDays(1),
            overallSpendingStatus = RemoteBudgetCalculationStatus.AVAILABLE,
            overallSpendingMessage = null,
            totalExpense = 300_000L,
            uncategorizedExpense = 0L,
            expenseTransactionCount = 2L,
            overallBudget = RemoteOverallBudgetSummary(
                budgetId = 1L,
                month = "2026-12",
                limitAmount = 5_000_000L,
                note = null,
                spentAmount = 300_000L,
                remainingAmount = 4_700_000L,
                overspentAmount = 0L,
                usagePercent = 6L,
                exactUsagePercent = BigDecimal("6.00"),
                nearLimit = false,
                overspent = false,
                calculationStatus = RemoteBudgetCalculationStatus.AVAILABLE,
                calculationMessage = null
            ),
            categoryBudgets = emptyList()
        )

        val overview = buildRemoteHomeOverview(
            transactions = remoteTxs,
            transactionsLoading = false,
            transactionsError = null,
            budgetSummary = summary,
            budgetLoading = false,
            budgetError = null,
            selectedMonth = YearMonth.of(2026, 12)
        )
        assertEquals(3_000_000L, overview.incomeTotal)
        assertEquals(300_000L, overview.expenseTotal)
        assertEquals(4_700_000L, overview.budget.remaining)

        val weekly = buildRemoteHomeWeeklySnapshot(
            transactions = remoteTxs,
            transactionsLoading = false,
            transactionsError = null,
            categories = categories,
            referenceDate = LocalDate.of(2026, 12, 4)
        )
        assertEquals(300_000L, weekly.weeklyExpenseTotal)
        assertEquals(2, weekly.weeklyCaptureCount)
        assertEquals(3, weekly.weeklyTransactionCount)

        val recent = buildRemoteRecentTransactions(remoteTxs, categories, LocalDate.of(2026, 12, 4))
        assertEquals(HomeSourceKind.PRODUCT_PHOTO, recent[0].sourceKind)
        assertEquals("Hôm nay, 08:15", recent[0].relativeTimeLabel)
        assertEquals(HomeSourceKind.RECEIPT, recent[1].sourceKind)
        assertEquals("Hôm qua, 19:00", recent[1].relativeTimeLabel)
        assertEquals(HomeSourceKind.MANUAL, recent[2].sourceKind)
        assertEquals("01/12", recent[2].relativeTimeLabel)
    }

    @Test
    fun formattersHandleZeroAndCompactAmountsSafely() {
        assertEquals("", formatCompactChartAmount(0L))
        assertEquals("500đ", formatCompactChartAmount(500L))
        assertEquals("120K", formatCompactChartAmount(120_000L))
        assertEquals("1.5M", formatCompactChartAmount(1_500_000L))
        assertEquals("Hôm nay, 08:30", formatRecentDateTimeLabel(LocalDate.of(2026, 12, 4), "08:30", LocalDate.of(2026, 12, 4)))
        assertEquals("Hôm qua, 17:20", formatRecentDateTimeLabel(LocalDate.of(2026, 12, 3), "17:20", LocalDate.of(2026, 12, 4)))
    }

    @Test
    fun customDateRangeFiltersLocalAndRemoteOverviewAndFormatsLabels() {
        val ref = LocalDate.of(2026, 12, 4)
        val localTxs = listOf(
            tx(1, "Lương", "Thu nhập", 12_000_000L, TransactionTypeUi.INCOME, "01/12/2026"),
            tx(2, "Cà phê", "Ăn uống", 50_000L, TransactionTypeUi.EXPENSE, "02/12/2026"),
            tx(3, "Siêu thị", "Mua sắm", 250_000L, TransactionTypeUi.EXPENSE, "03/12/2026"),
            tx(4, "Ăn tối", "Ăn uống", 150_000L, TransactionTypeUi.EXPENSE, "04/12/2026"),
            tx(5, "Cuối tuần", "Giải trí", 400_000L, TransactionTypeUi.EXPENSE, "08/12/2026")
        )
        val finance = FinanceState(
            budgets = listOf(MonthlyBudget("2026-12", null, 2_000_000L))
        )

        val customRange = HomeOverviewRange(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 4))
        val localOverview = buildLocalHomeOverview(
            transactions = localTxs,
            transactionsLoading = false,
            transactionsError = null,
            financeState = finance,
            financeLoading = false,
            financeError = null,
            selectedRange = customRange
        )
        assertTrue(localOverview.isAvailable)
        assertEquals(0L, localOverview.incomeTotal)
        assertEquals(400_000L, localOverview.expenseTotal)
        assertEquals(1_600_000L, localOverview.budget.remaining)
        assertEquals("Chi tiêu 03/12 – 04/12/2026", formatOverviewCardTitle(customRange))
        assertEquals("03/12 ~ 04/12", formatOverviewPillLabel(customRange, ref))
        assertEquals("03/12/2026 ~ 04/12/2026", formatRangePickerSummary(customRange.start, customRange.endInclusive))

        val singleDay = HomeOverviewRange(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 3))
        assertEquals("Chi tiêu ngày 03/12/2026", formatOverviewCardTitle(singleDay))
        assertEquals("03/12", formatOverviewPillLabel(singleDay, ref))

        val fullMonth = HomeOverviewRange.forMonth(YearMonth.of(2026, 12))
        assertEquals("Chi tiêu tháng 12, 2026", formatOverviewCardTitle(fullMonth))
        assertEquals("Tháng này", formatOverviewPillLabel(fullMonth, ref))

        val remoteTxs = listOf(
            RemoteTransaction(1L, 1L, "EXPENSE", "Ngày 01", BigDecimal("100000.00"), null, LocalDateTime.of(2026, 12, 1, 9, 0), null, "MANUAL"),
            RemoteTransaction(2L, 1L, "EXPENSE", "Ngày 03", BigDecimal("250000.00"), null, LocalDateTime.of(2026, 12, 3, 12, 0), null, "MANUAL"),
            RemoteTransaction(3L, 1L, "EXPENSE", "Ngày 04", BigDecimal("150000.00"), null, LocalDateTime.of(2026, 12, 4, 18, 0), null, "MANUAL")
        )
        val summary = RemoteMonthlyBudgetSummary(
            month = "2026-12",
            periodStart = LocalDate.of(2026, 12, 1),
            periodEndExclusive = LocalDate.of(2027, 1, 1),
            overallSpendingStatus = RemoteBudgetCalculationStatus.AVAILABLE,
            overallSpendingMessage = null,
            totalExpense = 500_000L,
            uncategorizedExpense = 0L,
            expenseTransactionCount = 3L,
            overallBudget = RemoteOverallBudgetSummary(
                budgetId = 1L,
                month = "2026-12",
                limitAmount = 2_000_000L,
                note = null,
                spentAmount = 500_000L,
                remainingAmount = 1_500_000L,
                overspentAmount = 0L,
                usagePercent = 25L,
                exactUsagePercent = BigDecimal("25.00"),
                nearLimit = false,
                overspent = false,
                calculationStatus = RemoteBudgetCalculationStatus.AVAILABLE,
                calculationMessage = null
            ),
            categoryBudgets = emptyList()
        )
        val remoteCustom = buildRemoteHomeOverview(
            transactions = remoteTxs,
            transactionsLoading = false,
            transactionsError = null,
            budgetSummary = summary,
            budgetLoading = false,
            budgetError = null,
            selectedRange = customRange
        )
        assertEquals(400_000L, remoteCustom.expenseTotal)
        assertEquals(1_600_000L, remoteCustom.budget.remaining)
    }
}
