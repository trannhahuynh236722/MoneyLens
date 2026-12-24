package com.moneylens.app.smartsnap

import com.moneylens.app.data.smartsnap.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class Vision08ProductMemoryTest {
    private lateinit var root: File
    private lateinit var repo: ProductMemoryRepository
    private val name = "Nước tẩy trang Cocoon Sen 310ml"

    @Before fun setup() {
        root = Files.createTempDirectory("vision08").toFile()
        repo = ProductMemoryRepository(root)
        ProductMemoryCache.clearAll()
    }

    @After fun cleanup() {
        ProductMemoryCache.clearAll()
        root.deleteRecursively()
    }

    private suspend fun buy(id: Long, price: Long, account: String = "qa-a") =
        repo.learnConfirmedPurchase(account, name, price, barcodeValue = "8938507683101",
            brand = "Cocoon", variant = "Sen", packageSize = "310ml", packageUnit = "ml",
            categoryId = 11, categoryName = "Mua sắm", transactionId = id,
            purchasedDateIso = "2026-12-${id.toString().padStart(2, '0')}T10:00:00")

    private suspend fun match(account: String = "qa-a", size: String = "310ml", variant: String = "Sen") =
        repo.matchProduct(account, null, name, "Cocoon", variant, size)

    @Test fun purchaseRescanEditRescanAndIsolation() = runBlocking {
        assertTrue(match() is ProductMemoryMatchOutcome.NoMatch)
        assertNotNull(buy(1, 145000))
        val first = (match() as ProductMemoryMatchOutcome.ExactMatch).entry
        assertEquals(145000L, first.lastConfirmedPrice)
        assertEquals("Mua sắm", first.categoryName)
        assertNotNull(buy(2, 150000))
        assertNotNull(buy(2, 150000))
        val second = (match() as ProductMemoryMatchOutcome.ExactMatch).entry
        assertEquals(150000L, second.lastConfirmedPrice)
        assertEquals(2, second.priceObservationCount)
        assertTrue(match("qa-b") is ProductMemoryMatchOutcome.NoMatch)
        assertFalse(match(size = "500ml") is ProductMemoryMatchOutcome.ExactMatch)
        assertFalse(match(variant = "Nghệ") is ProductMemoryMatchOutcome.ExactMatch)
        assertFalse(repo.matchProduct("qa-a", "8938507683999", "Kem khác", "Khác", "A", "310ml")
            is ProductMemoryMatchOutcome.ExactMatch)
    }

    @Test fun reconcileEditsAndDeletesWithoutLearningDrafts() = runBlocking {
        buy(1, 145000)
        buy(2, 150000)
        fun tx(id: Long, price: Long) = ConfirmedProductTransaction(id, name, price.toBigDecimal(),
            "2026-12-${id.toString().padStart(2, '0')}T10:00:00", 11, "Mua sắm")
        repo.reconcileProducts("qa-a", listOf(tx(1, 146000), tx(2, 150000)))
        assertEquals(150000L, (match() as ProductMemoryMatchOutcome.ExactMatch).entry.lastConfirmedPrice)
        repo.reconcileProducts("qa-a", listOf(tx(1, 146000)))
        assertEquals(146000L, (match() as ProductMemoryMatchOutcome.ExactMatch).entry.lastConfirmedPrice)
        repo.reconcileProducts("qa-a", emptyList())
        assertTrue(match() is ProductMemoryMatchOutcome.NoMatch)
        repo.learnConfirmedPurchase("qa-a", name, 999999, barcodeValue = "8938507683101",
            priceSource = PriceObservationSource.PERSONAL_HISTORY)
        assertTrue(match() is ProductMemoryMatchOutcome.NoMatch)
    }

    @Test fun visibleUnitPriceAndManualEditsWin() = runBlocking {
        val memory = requireNotNull(buy(1, 145000))
        val draft = SnapDraftResult(draftUuid = "qa", accountKey = "qa-a",
            scanType = SmartSnapScanType.PRODUCT, resolvedSourceType = SmartSnapSourceType.PRODUCT_SCAN,
            analysisSource = AnalysisSource.QUICK_SCAN, analysisStatus = AnalysisStatus.PARTIAL,
            buddyState = BuddyState.NEEDS_USER_REVIEW, originalImagePath = "fixture", transactionDateIso = "2026-12-01",
            extractedTitle = "Tên đã sửa", suggestedAmount = 160000, amountSource = AmountSource.USER_ENTERED,
            categoryId = 99, categoryName = "Đã sửa",
            userEditedFields = setOf(SmartSnapEditableField.TITLE, SmartSnapEditableField.AMOUNT, SmartSnapEditableField.CATEGORY))
        val merged = SmartResultFusion.applyMemoryCandidateSelection(draft, memory)
        assertEquals("Tên đã sửa", merged.extractedTitle)
        assertEquals(160000L, merged.suggestedAmount)
        assertEquals(99L, merged.categoryId)
        val visible = SmartResultFusion.applyMemoryCandidateSelection(
            draft.copy(userEditedFields = emptySet(), amountSource = AmountSource.VISIBLE_PRICE), memory)
        assertEquals(160000L, visible.suggestedAmount)
        assertEquals(AmountSource.VISIBLE_PRICE, visible.amountSource)
        assertTrue(draft.copy(userEditedFields = emptySet(), amountSource = AmountSource.PERSONAL_HISTORY)
            .reviewedPrices(emptyList(), name, 145000.toBigDecimal()).isEmpty())
    }

    @Test fun confirmedMemoryIdentityAcceptsNewUserPriceOnly() = runBlocking {
        val memory = requireNotNull(buy(1, 145000))
        val draft = SnapDraftResult(draftUuid = "qa", accountKey = "qa-a",
            scanType = SmartSnapScanType.PRODUCT, resolvedSourceType = SmartSnapSourceType.PRODUCT_SCAN,
            analysisSource = AnalysisSource.HYBRID_LOCAL_MEMORY, analysisStatus = AnalysisStatus.SUCCESS,
            buddyState = BuddyState.RECOGNIZED_SUCCESS, originalImagePath = "fixture",
            transactionDateIso = "2026-12-02", productName = name, extractedTitle = name,
            suggestedAmount = 150000, amountSource = AmountSource.USER_ENTERED,
            matchedMemoryId = memory.memoryId,
            fieldProvenance = mapOf(SmartSnapEditableField.TITLE to FieldProvenance.PRODUCT_MEMORY),
            userEditedFields = setOf(SmartSnapEditableField.AMOUNT))
        val prices = draft.reviewedPrices(emptyList(), name, 150000.toBigDecimal())
        assertEquals(1, prices.size)
        assertEquals(PriceObservationSource.USER_CONFIRMED, prices.single().source)
        assertTrue(draft.copy(amountSource = AmountSource.PERSONAL_HISTORY, userEditedFields = emptySet())
            .reviewedPrices(emptyList(), name, 145000.toBigDecimal()).isEmpty())
        assertTrue(draft.reviewedPrices(listOf(com.moneylens.app.ui.screens.transaction.TransactionItemUi(
            itemName = "Other")), name, 150000.toBigDecimal()).isEmpty())
    }
}
