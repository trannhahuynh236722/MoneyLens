package com.moneylens.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RealAppStoreSaveTest {

    @Test
    fun testSaveRealAppFixtureTransactionToSharedPreferences() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        val txStore = TransactionStore(context)
        val financeStore = FinanceStore(context)

        txStore.load()
        financeStore.load()

        // Ensure default wallet exists
        var defaultWallet = financeStore.state.wallets.find { !it.archived }
        if (defaultWallet == null) {
            val newWallet = FinanceWallet("w_qa_fixture", "Ví Tiền mặt", WalletKind.CASH, 500000L)
            financeStore.saveWallet(newWallet, makeDefault = true)
            defaultWallet = newWallet
        }

        val repo = ReceiptSaveRepository(txStore, financeStore, context)
        val draftId = 9999001L

        val saveResult = repo.saveReceiptTransaction(
            draftId = draftId,
            amount = 135000L,
            title = "Siêu thị Co.opmart",
            categoryName = "Ăn uống",
            dateLabel = "08/11/2026",
            timeLabel = "14:30",
            merchantName = "Co.opmart",
            noteText = "Kiểm thử Camera AI",
            selectedWalletId = defaultWallet.id,
            photoPath = ""
        )

        assertTrue(saveResult is ReceiptSaveResult.Success)
        val savedTxId = (saveResult as ReceiptSaveResult.Success).transactionId

        // Verify in-memory state
        val savedTx = txStore.transactions.find { it.id == savedTxId }
        assertNotNull(savedTx)
        assertEquals(135000L, savedTx!!.amount)
        assertEquals("Siêu thị Co.opmart", savedTx.title)
        assertEquals("Co.opmart", savedTx.merchant)
        assertEquals("Kiểm thử Camera AI", savedTx.note)
        assertEquals("Ăn uống", savedTx.category)
        assertEquals(defaultWallet.id, financeStore.state.assignments[savedTxId])

        // Reload fresh stores directly from disk (SharedPreferences)
        val reloadedTxStore = TransactionStore(context)
        val reloadedFinanceStore = FinanceStore(context)
        reloadedTxStore.load()
        reloadedFinanceStore.load()

        val reloadedTx = reloadedTxStore.transactions.find { it.id == savedTxId }
        assertNotNull(reloadedTx)
        assertEquals(135000L, reloadedTx!!.amount)
        assertEquals("Co.opmart", reloadedTx.merchant)
        assertEquals("Kiểm thử Camera AI", reloadedTx.note)
        assertEquals(defaultWallet.id, reloadedFinanceStore.state.assignments[savedTxId])
    }
}
