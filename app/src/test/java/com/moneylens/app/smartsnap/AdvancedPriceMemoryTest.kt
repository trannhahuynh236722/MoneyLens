package com.moneylens.app.smartsnap

import com.moneylens.app.data.smartsnap.*
import com.moneylens.app.ui.screens.transaction.TransactionItemUi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.math.BigDecimal

class AdvancedPriceMemoryTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun normalizesExplicitUnitsAndRejectsUnknownSizes() {
        val price = BigDecimal("18000")
        assertEquals(NormalizedPurchasePrice(BigDecimal("100000.00"), "L"), normalizePurchasePrice(price, "180 ml"))
        assertEquals(normalizePurchasePrice(price, "500 ml"), normalizePurchasePrice(price, "50 cl"))
        assertEquals(normalizePurchasePrice(price, "500 ml"), normalizePurchasePrice(price, "5 dl"))
        assertEquals(normalizePurchasePrice(price, "500 g"), normalizePurchasePrice(price, "0,5 kg"))
        assertEquals(normalizePurchasePrice(price, "1 g"), normalizePurchasePrice(price, "1000 mg"))
        assertEquals(NormalizedPurchasePrice(BigDecimal("18000.00"), "cái"), normalizePurchasePrice(price, "1 item"))
        assertNull(normalizePurchasePrice(price, "12 watt"))
        assertNull(normalizePurchasePrice(price, null))
        assertEquals(BigDecimal("333.33"), normalizePurchasePrice(BigDecimal("100"), "300 ml")?.amount)
    }

    @Test
    fun confirmedBasketAndReceiptLearnOnceAndKeepEditedObservationAndTransactionPrice() = runBlocking {
        val root = temporaryFolder.newFolder()
        val repository = ProductMemoryRepository(root)
        val item = TransactionItemUi("Sữa tươi Vinamilk Ít đường 180ml", quantity = BigDecimal.ONE,
            unitPrice = BigDecimal("18000"), lineTotal = BigDecimal("18000"))
        val basket = snapshot(SmartSnapSourceType.BASKET_SCAN, item, PriceObservationSource.USER_CONFIRMED)
        val receipt = snapshot(SmartSnapSourceType.RECEIPT_SCAN, item, PriceObservationSource.RECEIPT_OBSERVED)
        repository.learnSavedItems(basket, 0, listOf(item), "2026-12-08", null)
        repository.learnSavedItems(basket, 1, emptyList(), "2026-12-08", null)
        assertTrue(repository.listEntries("local").isEmpty())
        repository.learnSavedItems(basket, 1, listOf(item), "2026-12-08", null)
        repository.learnSavedItems(receipt, 2, listOf(item), "2026-12-09", null)
        val original = repository.listEntries("local").single()
        val latest = original.activeObservations.first()
        assertEquals(PriceObservationSource.RECEIPT_OBSERVED, latest.source)
        assertEquals(ReceiptFieldProvenance.OBSERVED, latest.provenance)
        assertFalse(repository.updateObservation("user_200", original.memoryId, latest.observationId, BigDecimal.ONE))
        assertTrue(repository.updateObservation("local", original.memoryId, latest.observationId, BigDecimal("16000")))

        val reopened = ProductMemoryRepository(root)
        reopened.learnSavedItems(receipt, 2, listOf(item), "2026-12-09", null)
        val updated = reopened.listEntries("local").single()
        assertEquals(2, updated.priceObservationCount)
        assertEquals(17000L, updated.averageConfirmedPrice)
        assertEquals(16000L, updated.lastConfirmedPrice)
        assertEquals(BigDecimal("18000"), updated.activeObservations.first().originalPrice)
        assertEquals(BigDecimal("18000"), item.unitPrice)
        assertTrue(updated.activeObservations.first().userEdited)
        assertTrue(reopened.deleteObservation("local", original.memoryId, latest.observationId))
        reopened.learnSavedItems(receipt, 2, listOf(item), "2026-12-09", null)
        assertEquals(1, reopened.listEntries("local").single().priceObservationCount)
        assertTrue(reopened.listEntries("user_200").isEmpty())
    }

    @Test
    fun comparesOnlySameProductVariantDimensionAndAccount() = runBlocking {
        val repository = ProductMemoryRepository(temporaryFolder.newFolder())
        suspend fun purchase(name: String, price: Long, id: Long, account: String = "local") =
            requireNotNull(repository.learnConfirmedPurchase(account, name, price,
                transactionId = id, purchaseQuantity = BigDecimal.ONE))
        val small = purchase("Sữa tươi Vinamilk Ít đường 180ml", 18000, 1)
        purchase("Sữa tươi Vinamilk Ít đường 1L", 85000, 2)
        purchase("Sữa tươi Vinamilk Có đường 1L", 50000, 3)
        purchase("Sữa tươi Vinamilk Ít đường 500g", 45000, 4)
        val foreign = purchase("Sữa tươi Vinamilk Ít đường 500ml", 1000, 5, "user_200")
        val summary = PriceIntelligenceEngine.summarizePurchases(small, repository.listEntries("local") + foreign)
        assertEquals(2, summary.comparablePackages.size)
        assertEquals("1L", summary.bestValue?.size)
        assertNull(summary.trend)
        val newer = purchase("Sữa tươi Vinamilk Ít đường 180ml", 19800, 6)
        val trend = PriceIntelligenceEngine.summarizePurchases(newer, emptyList())
        assertEquals(BigDecimal("105000.00"), trend.averageNormalizedPrice?.amount)
        assertEquals(PriceIntelligenceEngine.Trend.INCREASED, trend.trend)
    }

    @Test
    fun skipsUnknownPricesHistorySuggestionsAndUnconfirmedVisualIdentity() = runBlocking {
        val repository = ProductMemoryRepository(temporaryFolder.newFolder())
        val item = TransactionItemUi("Trà hoa nhài 500ml", unitPrice = BigDecimal("25000"))
        val historical = snapshot(SmartSnapSourceType.BASKET_SCAN, item, PriceObservationSource.PERSONAL_HISTORY)
        repository.learnSavedItems(historical, 1, listOf(item), "2026-12-10", null)
        val observed = snapshot(SmartSnapSourceType.BASKET_SCAN, item, PriceObservationSource.SHELF_LABEL_OBSERVED)
        repository.learnSavedItems(observed, 2, listOf(item.copy(unitPrice = null)), "2026-12-10", null)
        repository.learnSavedItems(observed.copy(purchasePriceEvidence = observed.purchasePriceEvidence?.mapValues {
            it.value.copy(identityConfirmed = false)
        }), 3, listOf(item), "2026-12-10", null)
        assertTrue(repository.listEntries("local").isEmpty())
    }

    private fun snapshot(type: SmartSnapSourceType, item: TransactionItemUi, source: PriceObservationSource) =
        SnapDraftResult(SnapDraftResult.newUuid(), "local", SmartSnapScanType.RECEIPT, type,
            AnalysisSource.QUICK_SCAN, AnalysisStatus.SUCCESS, BuddyState.NEEDS_USER_REVIEW, "",
            transactionDateIso = "2026-12-10T08:00:00", transactionItems = listOf(item),
            purchasePriceEvidence = mapOf(0 to PurchasePriceEvidence(source,
                if (source == PriceObservationSource.USER_CONFIRMED) ReceiptFieldProvenance.USER_CONFIRMED
                else ReceiptFieldProvenance.OBSERVED, requireNotNull(item.unitPrice))))
}

private suspend fun ProductMemoryRepository.learnSavedItems(
    draft: SnapDraftResult,
    transactionId: Long,
    savedItems: List<TransactionItemUi>,
    purchasedDate: String,
    merchant: String?
) {
    if (transactionId <= 0 || draft.resolvedSourceType == SmartSnapSourceType.PRODUCT_SCAN) return
    for (price in draft.reviewedPrices(savedItems, "", BigDecimal.ZERO)) {
        learnConfirmedPurchase(draft.accountKey, price.name, price.price.toLong(),
            transactionId = transactionId, transactionItemId = price.lineIndex, exactUnitPrice = price.price,
            purchaseQuantity = price.quantity, originalPrice = price.total, merchantName = merchant,
            purchasedDateIso = purchasedDate, priceSource = price.source, provenance = price.provenance)
    }
}
