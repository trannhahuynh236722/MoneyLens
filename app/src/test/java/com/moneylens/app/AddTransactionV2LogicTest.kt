package com.moneylens.app

import com.moneylens.app.data.TransactionSaveResult
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.form.ADD_TRANSACTION_QUICK_AMOUNTS
import com.moneylens.app.ui.screens.transaction.form.FormSaveOutcome
import com.moneylens.app.ui.screens.transaction.form.MAX_LOCAL_TRANSACTION_AMOUNT
import com.moneylens.app.ui.screens.transaction.form.buildVndVisualMapping
import com.moneylens.app.ui.screens.transaction.form.sanitizeLocalAmountInput
import com.moneylens.app.ui.screens.transaction.form.sanitizeRemoteAmountInput
import com.moneylens.app.ui.screens.transaction.form.saveLocalTransactionForm
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AddTransactionV2LogicTest {

    @Test
    fun `quick amount suggestions match exact 4 VND chips`() {
        assertEquals(listOf(25_000L, 50_000L, 100_000L, 200_000L), ADD_TRANSACTION_QUICK_AMOUNTS)
    }

    @Test
    fun `sanitizeLocalAmountInput strips formatting leading zeros and rejects overflow`() {
        assertEquals("", sanitizeLocalAmountInput(""))
        assertEquals("", sanitizeLocalAmountInput("000"))
        assertEquals("125000", sanitizeLocalAmountInput("125.000 đ"))
        assertEquals("350000", sanitizeLocalAmountInput("00350000"))
        assertEquals(
            MAX_LOCAL_TRANSACTION_AMOUNT.toString(),
            sanitizeLocalAmountInput(MAX_LOCAL_TRANSACTION_AMOUNT.toString(), "1000")
        )
        assertEquals(
            "1000",
            sanitizeLocalAmountInput("9999999999999999", "1000")
        )
    }

    @Test
    fun `sanitizeRemoteAmountInput normalizes comma decimals and enforces 2 decimal digits`() {
        assertEquals("", sanitizeRemoteAmountInput(""))
        assertEquals("45000.50", sanitizeRemoteAmountInput("45000,50"))
        assertEquals("45000.56", sanitizeRemoteAmountInput("45000.5678"))
        assertEquals("0.", sanitizeRemoteAmountInput("0."))
        assertEquals("0.25", sanitizeRemoteAmountInput(".25"))
        assertEquals("500", sanitizeRemoteAmountInput("000500"))
        assertEquals("500", sanitizeRemoteAmountInput("99999999999999.00", "500"))
    }

    @Test
    fun `buildVndVisualMapping produces formatted text and valid monotonic offsets`() {
        val empty = buildVndVisualMapping("", allowDecimal = false)
        assertEquals("", empty.transformedText)
        assertEquals(1, empty.originalToTransformed.size)
        assertEquals(1, empty.transformedToOriginal.size)

        val local = buildVndVisualMapping("350000", allowDecimal = false)
        assertEquals("350.000", local.transformedText)
        assertValidMapping("350000", local.transformedText, local.originalToTransformed, local.transformedToOriginal)

        val remote = buildVndVisualMapping("45000.50", allowDecimal = true)
        assertEquals("45.000,50", remote.transformedText)
        assertValidMapping("45000.50", remote.transformedText, remote.originalToTransformed, remote.transformedToOriginal)
    }

    private fun assertValidMapping(
        original: String,
        transformed: String,
        origToTrans: IntArray,
        transToOrig: IntArray
    ) {
        assertEquals(original.length + 1, origToTrans.size)
        assertEquals(transformed.length + 1, transToOrig.size)
        for (i in 0 until origToTrans.lastIndex) {
            assertTrue(origToTrans[i] <= origToTrans[i + 1])
            assertTrue(origToTrans[i] in 0..transformed.length)
        }
        assertEquals(transformed.length, origToTrans.last())
        for (i in 0 until transToOrig.lastIndex) {
            assertTrue(transToOrig[i] <= transToOrig[i + 1])
            assertTrue(transToOrig[i] in 0..original.length)
        }
        assertEquals(original.length, transToOrig.last())
    }

    @Test
    fun `saveLocalTransactionForm copies new attachment and sets hasImage true`() = runBlocking {
        val (ctx, txStore, _) = setupTestLocalStores()
        val inMemoryFinance = object : com.moneylens.app.data.FinanceStore(ctx) {
            init {
                loading = false
                state = com.moneylens.app.data.FinanceState(
                    wallets = listOf(
                        com.moneylens.app.data.FinanceWallet("w_local_1", "Ví Tiền mặt Test", com.moneylens.app.data.WalletKind.CASH, 1_000_000L, archived = false)
                    )
                )
            }

            override suspend fun assignTransaction(transactionId: Long, walletId: String?): String? {
                state = state.copy(
                    assignments = if (walletId == null) state.assignments - transactionId else state.assignments + (transactionId to walletId)
                )
                return null
            }
        }
        val draftFile = File(ctx.cacheFolder, "draft_attach.jpg").apply {
            writeBytes(byteArrayOf(0x11, 0x22, 0x33, 0x44))
        }
        val outcome = saveLocalTransactionForm(
            store = txStore,
            finance = inMemoryFinance,
            transactionId = null,
            draftId = 777L,
            title = "Mua cà phê",
            amountText = "50000",
            category = "Ăn uống",
            type = TransactionTypeUi.EXPENSE,
            date = "05/12/2026",
            note = "Test",
            recordTime = "09:30",
            recordIcon = "restaurant",
            selectedWalletId = "w_local_1",
            pendingAttachmentPath = draftFile.absolutePath,
            receiptsRootDir = ctx.filesFolder
        )
        assertTrue("Expected Saved but got $outcome", outcome is FormSaveOutcome.Saved)
        val saved = (outcome as FormSaveOutcome.Saved).transaction
        assertTrue(saved.hasImage)
        val persisted = File(ctx.filesFolder, "receipts/receipt_${saved.id}.jpg")
        assertTrue(persisted.exists())
        assertArrayEquals(byteArrayOf(0x11, 0x22, 0x33, 0x44), persisted.readBytes())
        assertFalse(draftFile.exists())
        assertEquals("w_local_1", inMemoryFinance.state.assignments[saved.id])
    }

    @Test
    fun `saveLocalTransactionForm rolls back copied attachment if transaction persistence fails`() = runBlocking {
        val ctx = TestContext()
        val failingStore = object : TrackedTransactionStore(ctx) {
            override suspend fun saveTransaction(item: TransactionUi): TransactionSaveResult {
                return TransactionSaveResult.Error("Disk error")
            }
        }
        val finStore = TrackedFinanceStore(ctx)
        val draftFile = File(ctx.cacheFolder, "draft_rollback.jpg").apply {
            writeBytes(byteArrayOf(0x01, 0x02, 0x03))
        }
        val outcome = saveLocalTransactionForm(
            store = failingStore,
            finance = finStore,
            transactionId = null,
            draftId = 888L,
            title = "Lỗi lưu",
            amountText = "25000",
            category = "Ăn uống",
            type = TransactionTypeUi.EXPENSE,
            date = "05/12/2026",
            note = "",
            recordTime = "10:00",
            recordIcon = "food",
            selectedWalletId = null,
            pendingAttachmentPath = draftFile.absolutePath,
            receiptsRootDir = ctx.filesFolder
        )
        assertTrue(outcome is FormSaveOutcome.StorageError)
        val copied = File(ctx.filesFolder, "receipts/receipt_888.jpg")
        assertFalse(copied.exists())
        assertTrue(draftFile.exists())
    }
}
