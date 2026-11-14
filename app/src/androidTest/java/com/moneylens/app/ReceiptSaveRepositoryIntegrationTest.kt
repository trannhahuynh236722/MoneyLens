package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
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
        val wrapper = object : ContextWrapper(base) {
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
}
