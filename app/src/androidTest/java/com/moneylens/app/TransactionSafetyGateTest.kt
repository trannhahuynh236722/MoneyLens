package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
import com.moneylens.app.ui.screens.transaction.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TransactionSafetyGateTest {
    private class Fixture : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
        val prefix = "safety_" + UUID.randomUUID()
        val root = File(baseContext.cacheDir, prefix).apply { mkdirs() }
        var failCommit = false
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val original = baseContext.getSharedPreferences("$prefix-$name", mode)
            return object : SharedPreferences by original {
                override fun edit(): SharedPreferences.Editor {
                    val editor = original.edit()
                    return object : SharedPreferences.Editor by editor {
                        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                            editor.putString(key, value)
                            return this
                        }
                        override fun commit() = if (failCommit) false else editor.commit()
                    }
                }
            }
        }
        fun close() {
            baseContext.deleteSharedPreferences("$prefix-transactions")
            baseContext.deleteSharedPreferences("$prefix-moneylens_finance")
            root.deleteRecursively()
        }
    }
    private fun fixture(block: suspend (Fixture, TransactionStore, FinanceStore) -> Unit) = runBlocking {
        val c = Fixture()
        try {
            val tx = TransactionStore(c).apply { load() }
            val finance = FinanceStore(c).apply { load() }
            assertNull(finance.saveWallet(FinanceWallet("w1", "Cash", WalletKind.CASH, 500000), true))
            assertNull(finance.saveWallet(FinanceWallet("w2", "Other", WalletKind.CASH, 500000), false))
            block(c, tx, finance)
        } finally { c.close() }
    }
    private fun item(id: Long = 100, key: String = "draft_100", image: Boolean = false) =
        TransactionUi(id = id, title = "Receipt", category = "Ăn uống", amount = 50000,
            type = TransactionTypeUi.EXPENSE, dateLabel = "09/11/2026", time = "14:00",
            merchant = "Shop", iconKey = "food", hasImage = image, note = "Note", idempotencyKey = key)
    private suspend fun save(repo: ReceiptSaveRepository, id: Long = 100, wallet: String? = "w1",
                             photo: String = "", amount: Long = 50000) =
        repo.saveReceiptTransaction(id, amount, "Receipt", "Ăn uống", "09/11/2026", "14:00",
            "Shop", "Note", wallet, photo)
    private fun photo(c: Context) = File(c.cacheDir, "source.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    private fun dest(c: Context, id: Long = 100) = File(c.filesDir, "receipts/receipt_$id.jpg")
    private fun hash(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).toList()

    @Test fun A_sameIdDifferentKeyDoesNotOverwrite() = fixture { c, tx, _ ->
        val original = item(key = "A")
        assertTrue(tx.insertNewTransaction(original) is TransactionSaveResult.Inserted)
        assertTrue(tx.insertNewTransaction(item(key = "B").copy(amount = 1)) is TransactionSaveResult.Conflict)
        assertEquals(listOf(original), tx.transactions)
        val reload = TransactionStore(c).apply { load() }
        assertEquals(listOf(original), reload.transactions)
    }

    @Test fun B_sameKeyDifferentIdReturnsOriginal() = fixture { _, tx, _ ->
        val original = item(key = "A")
        tx.insertNewTransaction(original)
        val result = tx.insertNewTransaction(item(200, "A"))
        assertEquals(TransactionSaveResult.AlreadyExists(original), result)
        assertEquals(listOf(original), tx.transactions)
    }

    @Test fun C_repositoryUsesAlreadyExistsId() = fixture { c, tx, finance ->
        val original = item(key = "draft_200")
        tx.insertNewTransaction(original)
        // Another insert wins after repository preflight; proposed ID is 200, existing ID is 100.
        val stale = object : TransactionStore(c) {
            init { loading = false }
            override suspend fun insertNewTransaction(item: TransactionUi): TransactionSaveResult {
                assertEquals(200L, item.id)
                return TransactionSaveResult.AlreadyExists(original)
            }
        }
        val result = save(ReceiptSaveRepository(stale, finance, c), id = 200)
        assertEquals(ReceiptSaveResult.Success(100), result)
        assertEquals("w1", finance.state.assignments[100])
        assertFalse(finance.state.assignments.containsKey(200))
        assertEquals(listOf(original), tx.transactions)
    }

    @Test fun D_retryAssignmentFailurePreservesTransaction() = fixture { c, tx, _ ->
        val original = item()
        tx.insertNewTransaction(original)
        val failing = object : FinanceStore(c) {
            override suspend fun assignTransaction(transactionId: Long, walletId: String?) = "fixture failure"
        }.apply { load() }
        assertTrue(save(ReceiptSaveRepository(tx, failing, c)) is ReceiptSaveResult.Error)
        assertEquals(listOf(original), tx.transactions)
        assertTrue(failing.state.assignments.isEmpty())
    }

    @Test fun E_retryDifferentWalletPreservesOriginal() = fixture { c, tx, finance ->
        tx.insertNewTransaction(item())
        finance.assignTransaction(100, "w1")
        assertTrue(save(ReceiptSaveRepository(tx, finance, c), wallet = "w2") is ReceiptSaveResult.Error)
        assertEquals("w1", finance.state.assignments[100])
        assertEquals(listOf(item()), tx.transactions)
    }

    @Test fun F_existingImageNeverOverwrittenOrLinked() = fixture { c, tx, finance ->
        val old = dest(c).apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(9, 8, 7)) }
        val before = hash(old)
        val source = photo(c)
        assertTrue(save(ReceiptSaveRepository(tx, finance, c), photo = source.path) is ReceiptSaveResult.Error)
        assertEquals(before, hash(old))
        assertTrue(tx.transactions.isEmpty())
        assertTrue(finance.state.assignments.isEmpty())
        assertTrue(source.exists())
    }

    @Test fun G_failedAssignmentAndRollbackRetainsReferencedImage() = fixture { c, _, _ ->
        val tx = object : TransactionStore(c) {
            override suspend fun delete(id: Long) = false
        }.apply { load() }
        val finance = object : FinanceStore(c) {
            override suspend fun assignTransaction(transactionId: Long, walletId: String?) = "fixture failure"
        }.apply { load() }
        val source = photo(c)
        val result = save(ReceiptSaveRepository(tx, finance, c), photo = source.path)
        assertTrue(result is ReceiptSaveResult.Error && result.message.contains("CẢNH BÁO"))
        assertEquals(1, tx.transactions.size)
        assertTrue(tx.transactions.single().hasImage)
        assertEquals(hash(source), hash(dest(c)))
        val reloaded = TransactionStore(c).apply { load() }
        assertEquals(tx.transactions, reloaded.transactions)
    }

    @Test fun H_freshStoresAndRepositoryRetryFromRealPreferences() = fixture { c, tx, finance ->
        val result = save(ReceiptSaveRepository(tx, finance, c))
        assertEquals(ReceiptSaveResult.Success(100), result)
        val freshTx = TransactionStore(c).apply { load() }
        val freshFinance = FinanceStore(c).apply { load() }
        assertEquals(result, save(ReceiptSaveRepository(freshTx, freshFinance, c)))
        val again = TransactionStore(c).apply { load() }
        val againFinance = FinanceStore(c).apply { load() }
        assertNull(again.error)
        assertNull(againFinance.error)
        assertEquals(listOf(item()), again.transactions)
        assertEquals(mapOf(100L to "w1"), againFinance.state.assignments)
    }

    @Test fun changedRequestAndMissingFinanceAreRejected() = fixture { c, tx, finance ->
        tx.insertNewTransaction(item())
        assertTrue(save(ReceiptSaveRepository(tx, finance, c), amount = 60000) is ReceiptSaveResult.Error)
        assertTrue(save(ReceiptSaveRepository(tx, null, c)) is ReceiptSaveResult.Error)
        assertTrue(save(ReceiptSaveRepository(tx, finance, c), wallet = null) is ReceiptSaveResult.Error)
        assertEquals(listOf(item()), tx.transactions)
        assertTrue(finance.state.assignments.isEmpty())
    }

    @Test fun failedInsertAndFailedDeletePreserveForeignImage() = fixture { c, tx, finance ->
        val original = item(image = true)
        tx.insertNewTransaction(original)
        val old = dest(c).apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(9, 8, 7)) }
        val before = hash(old)
        c.failCommit = true
        assertFalse(tx.delete(100))
        assertEquals(before, hash(old))
        assertEquals(listOf(original), tx.transactions)
        val source = photo(c)
        assertTrue(save(ReceiptSaveRepository(tx, finance, c), id = 200, photo = source.path) is ReceiptSaveResult.Error)
        assertFalse(dest(c, 200).exists())
        assertEquals(before, hash(old))
        assertEquals(listOf(original), tx.transactions)
    }

    @Test fun missingRequestedImageIsExplicitError() = fixture { c, tx, finance ->
        assertTrue(save(ReceiptSaveRepository(tx, finance, c), photo = File(c.cacheDir, "missing.jpg").path) is ReceiptSaveResult.Error)
        assertTrue(tx.transactions.isEmpty())
    }
}
