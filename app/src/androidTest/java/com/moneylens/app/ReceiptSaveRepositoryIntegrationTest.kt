package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
import com.moneylens.app.data.smartsnap.*
import com.moneylens.app.ui.screens.transaction.TransactionItemUi
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ReceiptSaveRepositoryIntegrationTest {

    private fun isolatedStores(block: suspend (Context, TransactionStore, FinanceStore) -> Unit) = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "moneylens_qa_e2e_${UUID.randomUUID()}"
        val fixtureFiles = File(base.cacheDir, prefix).apply { mkdirs() }
        val wrapper = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = fixtureFiles
            override fun getNoBackupFilesDir(): File = File(fixtureFiles, "no_backup").apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences("$prefix-$name", mode)
        }
        val txStore = TransactionStore(wrapper)
        val financeStore = FinanceStore(wrapper)
        txStore.load()
        financeStore.load()

        // Create fixture active wallet
        financeStore.saveWallet(FinanceWallet("w_qa_cash", "Ví QA Tiền mặt", WalletKind.CASH, 500000L), makeDefault = true)

        try {
            block(wrapper, txStore, financeStore)
        } finally {
            base.deleteSharedPreferences("$prefix-moneylens_finance")
            base.deleteSharedPreferences("$prefix-transactions")
            fixtureFiles.deleteRecursively()
        }
    }

    @Test
    fun testRealEndToEndSaveTransactionPersistsToDiskAndAssignsWallet() = isolatedStores { context, txStore, financeStore ->
        val repo = ReceiptSaveRepository(txStore, financeStore, context)

        val draftId = 8888001L
        val result = repo.saveReceiptTransaction(
            draftId = draftId,
            amount = 135000L,
            title = "Siêu thị Co.opmart",
            categoryName = "Ăn uống",
            dateLabel = "08/11/2026",
            timeLabel = "14:30",
            merchantName = "Co.opmart",
            noteText = "Kiểm thử Camera AI",
            selectedWalletId = "w_qa_cash",
            photoPath = ""
        )

        assertTrue(result is ReceiptSaveResult.Success)
        val savedTxId = (result as ReceiptSaveResult.Success).transactionId

        // 1. Verify in-memory state
        assertEquals(1, txStore.transactions.size)
        val item = txStore.transactions.first()
        assertEquals(savedTxId, item.id)
        assertEquals(135000L, item.amount)
        assertEquals("Siêu thị Co.opmart", item.title)
        assertEquals("Co.opmart", item.merchant)
        assertEquals("Kiểm thử Camera AI", item.note)
        assertEquals("Ăn uống", item.category)
        assertEquals("w_qa_cash", financeStore.state.assignments[savedTxId])

        // 2. Reload fresh stores from disk/SharedPreferences to verify persistence
        val reloadedTxStore = TransactionStore(context)
        val reloadedFinanceStore = FinanceStore(context)
        reloadedTxStore.load()
        reloadedFinanceStore.load()

        assertEquals(1, reloadedTxStore.transactions.size)
        val reloadedItem = reloadedTxStore.transactions.first()
        assertEquals(savedTxId, reloadedItem.id)
        assertEquals(135000L, reloadedItem.amount)
        assertEquals("Co.opmart", reloadedItem.merchant)
        assertEquals("Kiểm thử Camera AI", reloadedItem.note)
        assertEquals("w_qa_cash", reloadedFinanceStore.state.assignments[savedTxId])

        // 3. Test Idempotency: resubmitting same draftId does NOT create duplicate transaction
        val duplicateResult = repo.saveReceiptTransaction(
            draftId = draftId,
            amount = 135000L,
            title = "Siêu thị Co.opmart",
            categoryName = "Ăn uống",
            dateLabel = "08/11/2026",
            timeLabel = "14:30",
            merchantName = "Co.opmart",
            noteText = "Kiểm thử Camera AI",
            selectedWalletId = "w_qa_cash",
            photoPath = ""
        )

        assertTrue(duplicateResult is ReceiptSaveResult.Success)
        assertEquals(savedTxId, (duplicateResult as ReceiptSaveResult.Success).transactionId)
        assertEquals(1, txStore.transactions.size) // No duplicate transaction added!
    }

    @Test
    fun restartRecoversCommittedPriceWithoutChangingTransactionOrWallet() = isolatedStores { context, transactions, finance ->
        val price = 25000.toBigDecimal()
        val item = TransactionItemUi("Trà hoa nhài 500ml", quantity = 1.toBigDecimal(),
            unitPrice = price, lineTotal = price)
        val draft = SnapDraftResult(SnapDraftResult.newUuid(), "local", SmartSnapScanType.RECEIPT,
            SmartSnapSourceType.RECEIPT_SCAN, AnalysisSource.QUICK_SCAN, AnalysisStatus.SUCCESS,
            BuddyState.NEEDS_USER_REVIEW, "", transactionDateIso = "2026-12-10T08:00:00",
            transactionItems = listOf(item), purchasePriceEvidence = mapOf(0 to PurchasePriceEvidence(
                PriceObservationSource.RECEIPT_OBSERVED, ReceiptFieldProvenance.OBSERVED, price)))
        val blocked = File(SmartSnapPrivacyStorage.rootDir(context.filesDir), "product_memory_v1.tmp")
        assertTrue(blocked.mkdirs())
        assertEquals(500000L, finance.state.walletBalance("w_qa_cash", transactions.transactions))

        val result = ReceiptSaveRepository(transactions, finance, context).saveReceiptTransaction(
            80L, 25000L, "Receipt QA", "Ăn uống", "10/12/2026", "08:00",
            null, null, "w_qa_cash", "", items = listOf(item), priceDraft = draft)
        assertTrue(result is ReceiptSaveResult.Success)
        val beforeRecovery = transactions.transactions.toList()
        assertEquals(1, beforeRecovery.size)
        assertEquals(475000L, finance.state.walletBalance("w_qa_cash", beforeRecovery))
        assertTrue(ProductMemoryRepository(context).listEntries("local").isEmpty())
        assertTrue(blocked.delete())

        val reloadedTransactions = TransactionStore(context).apply { load() }
        val reloadedFinance = FinanceStore(context).apply { load() }
        repeat(2) {
            PriceLearningJournal(context).recover("local", reloadedTransactions, reloadedFinance) { true }
        }
        val observations = ProductMemoryRepository(context).listEntries("local").single().activeObservations
        assertEquals(price, observations.single().unitPrice)
        assertEquals(beforeRecovery, reloadedTransactions.transactions)
        assertEquals(475000L, reloadedFinance.state.walletBalance("w_qa_cash", reloadedTransactions.transactions))
    }

}
