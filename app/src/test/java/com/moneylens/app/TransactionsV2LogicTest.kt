package com.moneylens.app

import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.RemoteCategoryOwnership
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteFinanceCategory
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.ui.screens.home.HomeSourceKind
import com.moneylens.app.ui.screens.transaction.TransactionPeriodFilter
import com.moneylens.app.ui.screens.transaction.TransactionSortOption
import com.moneylens.app.ui.screens.transaction.TransactionSourceFilter
import com.moneylens.app.ui.screens.transaction.TransactionTypeFilter
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.buildTransactionsV2State
import com.moneylens.app.ui.screens.transaction.mapLocalTransactionsToCards
import com.moneylens.app.ui.screens.transaction.mapRemoteTransactionsToCards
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

class TransactionsV2LogicTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val refDate = LocalDate.of(2026, 12, 5)

    private fun tx(
        id: Long,
        title: String,
        category: String,
        amount: Long,
        type: TransactionTypeUi,
        date: String,
        time: String = "09:00",
        merchant: String? = null,
        hasImage: Boolean = false,
        note: String? = null,
        idempotencyKey: String? = null
    ) = TransactionUi(
        id = id,
        title = title,
        category = category,
        amount = amount,
        type = type,
        dateLabel = date,
        time = time,
        merchant = merchant,
        iconKey = "food",
        hasImage = hasImage,
        note = note,
        idempotencyKey = idempotencyKey
    )

    @Test
    fun monthlySummaryRemainsStableUnderFiltersAndDeduplicatesSharedCaptures() {
        val receiptsDir = File(tempFolder.root, "receipts").apply { mkdirs() }
        val sharedFile = File(receiptsDir, "receipt_1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val productFile = File(receiptsDir, "receipt_3.jpg").apply { writeBytes(byteArrayOf(4, 5, 6)) }

        val txs = listOf(
            tx(1, "Co.opmart Sữa", "Mua sắm", 50_000L, TransactionTypeUi.EXPENSE, "05/12/2026", "18:00", merchant = "Co.opmart", hasImage = true, idempotencyKey = "capture:coop:1"),
            tx(2, "Co.opmart Bánh", "Mua sắm", 80_000L, TransactionTypeUi.EXPENSE, "05/12/2026", "18:00", merchant = "Co.opmart", hasImage = true, idempotencyKey = "capture:coop:2"),
            tx(3, "Bánh sừng bò", "Ăn uống", 35_000L, TransactionTypeUi.EXPENSE, "05/12/2026", "08:30", hasImage = true, note = "Bữa sáng", idempotencyKey = "product_3"),
            tx(4, "Ảnh bị xóa", "Ăn uống", 40_000L, TransactionTypeUi.EXPENSE, "04/12/2026", "12:00", hasImage = true, idempotencyKey = "draft_4"),
            tx(5, "Lương tháng 12", "Thu nhập", 12_000_000L, TransactionTypeUi.INCOME, "01/12/2026", "09:00"),
            tx(6, "Tháng trước", "Ăn uống", 250_000L, TransactionTypeUi.EXPENSE, "15/11/2026", "11:00")
        )

        val cards = mapLocalTransactionsToCards(
            transactions = txs,
            financeState = FinanceState(),
            filesDir = tempFolder.root,
            photoFileResolver = { item ->
                when (item.id) {
                    1L, 2L -> sharedFile
                    3L -> productFile
                    4L -> File(receiptsDir, "missing_4.jpg")
                    else -> null
                }
            }
        )

        // Broken file is honestly flagged while preserving source info
        val missingCard = cards.first { it.id == 4L }
        assertTrue(missingCard.hasPhotoAttachment)
        assertTrue(missingCard.isImageBroken)
        assertNull(missingCard.imagePath)

        // Unfiltered Dec 2026: 5 txs, 3 unique captures (coop shared + product_3 + draft_4)
        val decFull = buildTransactionsV2State(
            allCards = cards,
            selectedMonth = YearMonth.of(2026, 12),
            referenceDate = refDate
        )
        assertEquals(205_000L, decFull.summary.monthlyExpenseTotal)
        assertEquals(12_000_000L, decFull.summary.monthlyIncomeTotal)
        assertEquals(5, decFull.summary.monthlyTransactionCount)
        assertEquals(3, decFull.summary.monthlyCaptureCount)
        assertEquals(5, decFull.summary.filteredTransactionCount)
        assertEquals(3, decFull.summary.filteredCaptureCount)

        // Filter by PRODUCT source -> monthly totals MUST stay unchanged, filtered cards only show product_3
        val productFiltered = buildTransactionsV2State(
            allCards = cards,
            selectedMonth = YearMonth.of(2026, 12),
            sourceFilter = TransactionSourceFilter.PRODUCT,
            referenceDate = refDate
        )
        assertEquals(205_000L, productFiltered.summary.monthlyExpenseTotal)
        assertEquals(12_000_000L, productFiltered.summary.monthlyIncomeTotal)
        assertEquals(listOf(3L), productFiltered.filteredCards.map { it.id })
        assertEquals(1, productFiltered.summary.filteredCaptureCount)

        // Filter by RECEIPT + search "co.opmart" -> returns 2 items sharing 1 capture
        val receiptFiltered = buildTransactionsV2State(
            allCards = cards,
            selectedMonth = YearMonth.of(2026, 12),
            sourceFilter = TransactionSourceFilter.RECEIPT,
            query = "coopmart".take(4), // test merchant "Co.opmart" via query
            referenceDate = refDate
        )
        // Wait: "coop" matches "Co.opmart"? Let's query "co.op"
        val receiptCoop = buildTransactionsV2State(
            allCards = cards,
            selectedMonth = YearMonth.of(2026, 12),
            sourceFilter = TransactionSourceFilter.RECEIPT,
            query = "co.op",
            referenceDate = refDate
        )
        assertEquals(listOf(2L, 1L), receiptCoop.filteredCards.map { it.id })
        assertEquals(1, receiptCoop.summary.filteredCaptureCount)
        assertEquals(205_000L, receiptCoop.summary.monthlyExpenseTotal)
        assertTrue(receiptFiltered.filteredCards.isEmpty())
    }

    @Test
    fun dayGroupingAndSortingKeepOrderAndComputeDayTotalsAccurately() {
        val txs = listOf(
            tx(1, "Sáng nay", "Ăn uống", 35_000L, TransactionTypeUi.EXPENSE, "05/12/2026", "08:00"),
            tx(2, "Trưa nay", "Ăn uống", 65_000L, TransactionTypeUi.EXPENSE, "05/12/2026", "12:00"),
            tx(3, "Hôm qua", "Di chuyển", 50_000L, TransactionTypeUi.EXPENSE, "04/12/2026", "17:00"),
            tx(4, "Đầu tháng", "Thu nhập", 5_000_000L, TransactionTypeUi.INCOME, "01/12/2026", "09:00")
        )
        val cards = mapLocalTransactionsToCards(txs, FinanceState(), tempFolder.root)

        val newest = buildTransactionsV2State(
            allCards = cards,
            selectedMonth = YearMonth.of(2026, 12),
            sortOption = TransactionSortOption.NEWEST,
            referenceDate = refDate
        )
        assertEquals(3, newest.dayGroups.size)
        assertEquals("Hôm nay", newest.dayGroups[0].headerLabel)
        assertEquals("05/12/2026", newest.dayGroups[0].dateSubLabel)
        assertEquals(100_000L, newest.dayGroups[0].filteredExpenseTotal)
        assertEquals("Hôm qua", newest.dayGroups[1].headerLabel)
        assertEquals("01/12/2026", newest.dayGroups[2].headerLabel)
        assertEquals(5_000_000L, newest.dayGroups[2].filteredIncomeTotal)

        // Amount ascending must NOT reorder cards back into date order
        val asc = buildTransactionsV2State(
            allCards = cards,
            selectedMonth = YearMonth.of(2026, 12),
            sortOption = TransactionSortOption.AMOUNT_ASC,
            referenceDate = refDate
        )
        assertEquals(listOf(1L, 3L, 2L, 4L), asc.filteredCards.map { it.id })
        assertEquals(listOf(1L, 3L, 2L, 4L), asc.dayGroups.flatMap { it.items }.map { it.id })

        // Type filter separates INCOME vs EXPENSE without altering monthly totals
        val incomeOnly = buildTransactionsV2State(
            allCards = cards,
            selectedMonth = YearMonth.of(2026, 12),
            typeFilter = TransactionTypeFilter.INCOME,
            referenceDate = refDate
        )
        assertEquals(listOf(4L), incomeOnly.filteredCards.map { it.id })
        assertEquals(150_000L, incomeOnly.summary.monthlyExpenseTotal)
        assertEquals(5_000_000L, incomeOnly.summary.monthlyIncomeTotal)
    }

    @Test
    fun remoteMappingRespectsSourceTypesIgnoresTransfersAndNeverFakesImages() {
        val cats = listOf(
            RemoteFinanceCategory(10L, RemoteCategoryOwnership.SYSTEM, true, "Ăn uống", RemoteCategoryType.EXPENSE, "food", "#D9AD91", true, true, false),
            RemoteFinanceCategory(11L, RemoteCategoryOwnership.SYSTEM, true, "Lương", RemoteCategoryType.INCOME, "wallet", "#B5C2AE", false, true, false)
        )
        val remoteTxs = listOf(
            RemoteTransaction(1L, 10L, "EXPENSE", "Cơm trưa", BigDecimal("55000.00"), "Quán Ngon", LocalDateTime.of(2026, 12, 5, 12, 10), "Ngon", "PRODUCT_SCAN"),
            RemoteTransaction(2L, 10L, "EXPENSE", "WinMart", BigDecimal("210000.00"), "WinMart", LocalDateTime.of(2026, 12, 4, 18, 20), null, "RECEIPT_SCAN"),
            RemoteTransaction(3L, 11L, "INCOME", "Thưởng", BigDecimal("1000000.00"), null, LocalDateTime.of(2026, 12, 1, 9, 0), null, "MANUAL"),
            RemoteTransaction(4L, null, "TRANSFER", "Chuyển ví", BigDecimal("500000.00"), null, LocalDateTime.of(2026, 12, 5, 10, 0), null, "TRANSFER")
        )

        val cards = mapRemoteTransactionsToCards(remoteTxs, cats)
        assertEquals(3, cards.size) // TRANSFER excluded

        val product = cards.first { it.id == 1L }
        assertEquals(HomeSourceKind.PRODUCT_PHOTO, product.sourceKind)
        assertEquals("Ăn uống", product.categoryName)
        assertFalse(product.hasPhotoAttachment)
        assertNull(product.imagePath)

        val receipt = cards.first { it.id == 2L }
        assertEquals(HomeSourceKind.RECEIPT, receipt.sourceKind)

        val manual = cards.first { it.id == 3L }
        assertEquals(HomeSourceKind.MANUAL, manual.sourceKind)

        val state = buildTransactionsV2State(
            allCards = cards,
            selectedMonth = null,
            periodFilter = TransactionPeriodFilter.ALL,
            query = "quan ngon",
            referenceDate = refDate
        )
        assertEquals(listOf(1L), state.filteredCards.map { it.id })
        assertEquals(265_000L, state.summary.monthlyExpenseTotal)
        assertEquals(1_000_000L, state.summary.monthlyIncomeTotal)
        assertEquals(2, state.summary.monthlyCaptureCount)
    }
}
