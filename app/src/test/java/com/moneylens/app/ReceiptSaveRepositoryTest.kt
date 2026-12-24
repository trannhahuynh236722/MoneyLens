package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.moneylens.app.data.*
import com.moneylens.app.data.smartsnap.*
import com.moneylens.app.ui.screens.transaction.TransactionItemUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class ReceiptSaveRepositoryTest {

    private class TestSharedPreferences : SharedPreferences {
        private val storage = mutableMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = storage
        override fun getString(key: String?, defValue: String?): String? = storage[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = storage[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = storage[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = storage[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = storage[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = storage.containsKey(key)
        override fun edit(): SharedPreferences.Editor = TestEditor()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        inner class TestEditor : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { storage[key!!] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {}
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { storage[key!!] = value }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { storage[key!!] = value }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { storage[key!!] = value }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { storage[key!!] = value }
            override fun remove(key: String?): SharedPreferences.Editor = apply { storage.remove(key) }
            override fun clear(): SharedPreferences.Editor = apply { storage.clear() }
            override fun commit(): Boolean = true
            override fun apply() {}
        }
    }

    private class TestContext : ContextWrapper(null) {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "moneylens_test_${UUID.randomUUID()}").apply { mkdirs() }
        val cacheFolder = File(tempDir, "cache").apply { mkdirs() }
        val filesFolder = File(tempDir, "files").apply { mkdirs() }
        val prefsMap = mutableMapOf<String, TestSharedPreferences>()

        override fun getCacheDir(): File = cacheFolder
        override fun getFilesDir(): File = filesFolder
        override fun getNoBackupFilesDir(): File = File(tempDir, "no_backup").apply { mkdirs() }
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            return prefsMap.getOrPut(name) { TestSharedPreferences() }
        }
    }

    private class FakeTransactionStore(context: Context) : TransactionStore(context) {
        val savedItems = mutableListOf<TransactionUi>()
        var simulateSaveError = false
        var simulateDeleteError = false

        init {
            loading = false
        }

        override suspend fun insertNewTransaction(item: TransactionUi): TransactionSaveResult {
            if (simulateSaveError) return TransactionSaveResult.Error("Simulated persistence failure")
            savedItems.find { it.idempotencyKey == item.idempotencyKey }?.let { return TransactionSaveResult.AlreadyExists(it) }
            if (savedItems.any { it.id == item.id }) return TransactionSaveResult.Conflict("ID collision")
            savedItems.add(item)
            transactions = savedItems.toList()
            return TransactionSaveResult.Inserted(item)
        }

        override suspend fun delete(id: Long): Boolean {
            if (simulateDeleteError) return false
            savedItems.removeAll { it.id == id }
            transactions = savedItems
            return true
        }
    }

    private class FakeFinanceStore(context: Context) : FinanceStore(context) {
        var simulateAssignError = false

        init {
            loading = false
            state = FinanceState(
                wallets = listOf(
                    FinanceWallet("w1", "Ví Tiền mặt", WalletKind.CASH, 500000L, archived = false),
                    FinanceWallet("w_archived", "Ví cũ", WalletKind.CASH, 100000L, archived = true)
                )
            )
        }

        override suspend fun assignTransaction(transactionId: Long, walletId: String?): String? {
            if (simulateAssignError) return "Mô phỏng lỗi gán ví"
            if (walletId != null && state.wallets.none { it.id == walletId && !it.archived }) {
                return "Ví không hợp lệ"
            }
            state = state.copy(assignments = state.assignments + (transactionId to (walletId ?: "")))
            return null
        }
    }

    @Test
    fun learnsOnlyAfterLocalTransactionAndWalletAssignmentSucceed() = runBlocking {
        val context = TestContext()
        val transactions = FakeTransactionStore(context)
        val finance = FakeFinanceStore(context)
        val repository = ReceiptSaveRepository(transactions, finance, context)
        val memory = ProductMemoryRepository(context)
        val item = TransactionItemUi("Trà hoa nhài 500ml", quantity = 1.toBigDecimal(),
            unitPrice = 25000.toBigDecimal(), lineTotal = 25000.toBigDecimal())
        val draft = SnapDraftResult(SnapDraftResult.newUuid(), "local", SmartSnapScanType.RECEIPT,
            SmartSnapSourceType.RECEIPT_SCAN, AnalysisSource.QUICK_SCAN, AnalysisStatus.SUCCESS,
            BuddyState.NEEDS_USER_REVIEW, "", transactionDateIso = "2026-12-10T08:00:00",
            transactionItems = listOf(item), purchasePriceEvidence = mapOf(0 to PurchasePriceEvidence(
                PriceObservationSource.RECEIPT_OBSERVED, ReceiptFieldProvenance.OBSERVED, 25000.toBigDecimal())))
        suspend fun save() = repository.saveReceiptTransaction(
            7L, 25000L, "Hóa đơn QA", "Ăn uống", "10/12/2026", "08:00",
            null, null, "w1", "", items = listOf(item), priceDraft = draft)
        finance.simulateAssignError = true
        assertTrue(save() is ReceiptSaveResult.Error)
        assertTrue(memory.listEntries("local").isEmpty())
        assertTrue(transactions.transactions.isEmpty())
        finance.simulateAssignError = false
        assertTrue(save() is ReceiptSaveResult.Success)
        assertTrue(save() is ReceiptSaveResult.Success)
        val entry = memory.listEntries("local").single()
        assertEquals(1, entry.priceObservationCount)
        assertTrue(memory.deleteObservation("local", entry.memoryId, entry.activeObservations.single().observationId))
        assertEquals(listOf(item), transactions.transactions.single().items)
        assertEquals(25000L, transactions.transactions.single().amount)
        assertEquals("w1", finance.state.assignments[transactions.transactions.single().id])
    }

    @Test
    fun testValidReceiptTransactionSaveSucceeds() = runBlocking {
        val testContext = TestContext()
        val txStore = FakeTransactionStore(testContext)
        val financeStore = FakeFinanceStore(testContext)

        val repo = ReceiptSaveRepository(txStore, financeStore, testContext)

        val result = repo.saveReceiptTransaction(
            draftId = 1001L,
            amount = 135000L,
            title = "Siêu thị Co.opmart",
            categoryName = "Ăn uống",
            dateLabel = "08/11/2026",
            timeLabel = "14:30",
            merchantName = "Co.opmart",
            noteText = "Sữa Vinamilk",
            selectedWalletId = "w1",
            photoPath = ""
        )

        assertTrue(result is ReceiptSaveResult.Success)
        assertEquals(1, txStore.savedItems.size)
        assertEquals(135000L, txStore.savedItems.first().amount)
        assertEquals("Siêu thị Co.opmart", txStore.savedItems.first().title)
        assertEquals("draft_1001", txStore.savedItems.first().idempotencyKey)
        assertEquals("w1", financeStore.state.assignments[1001L])
    }

    @Test
    fun testIdempotencyRecoveryAcrossFreshRepositoryInstance() = runBlocking {
        val testContext = TestContext()
        val txStore = FakeTransactionStore(testContext)
        val financeStore = FakeFinanceStore(testContext)

        val repo1 = ReceiptSaveRepository(txStore, financeStore, testContext)
        val draftId = 5555L

        val result1 = repo1.saveReceiptTransaction(
            draftId = draftId,
            amount = 135000L,
            title = "Siêu thị Co.opmart",
            categoryName = "Ăn uống",
            dateLabel = "08/11/2026",
            timeLabel = "14:30",
            merchantName = "Co.opmart",
            noteText = "Lần 1",
            selectedWalletId = "w1",
            photoPath = ""
        )
        assertTrue(result1 is ReceiptSaveResult.Success)
        val txId1 = (result1 as ReceiptSaveResult.Success).transactionId

        // Create fresh repository instance (simulating process restart)
        val repo2 = ReceiptSaveRepository(txStore, financeStore, testContext)

        val result2 = repo2.saveReceiptTransaction(
            draftId = draftId,
            amount = 135000L,
            title = "Siêu thị Co.opmart",
            categoryName = "Ăn uống",
            dateLabel = "08/11/2026",
            timeLabel = "14:30",
            merchantName = "Co.opmart",
            noteText = "Lần 1",
            selectedWalletId = "w1",
            photoPath = ""
        )

        assertTrue(result2 is ReceiptSaveResult.Success)
        val txId2 = (result2 as ReceiptSaveResult.Success).transactionId
        assertEquals("Resubmitting same draft returns existing tx ID", txId1, txId2)
        assertEquals("Exactly 1 transaction created", 1, txStore.savedItems.size)
    }

    @Test
    fun testValidationRejectsZeroAmount() = runBlocking {
        val testContext = TestContext()
        val txStore = FakeTransactionStore(testContext)
        val financeStore = FakeFinanceStore(testContext)

        val repo = ReceiptSaveRepository(txStore, financeStore, testContext)

        val result = repo.saveReceiptTransaction(
            draftId = 1002L,
            amount = 0L,
            title = "Hóa đơn siêu thị",
            categoryName = "Ăn uống",
            dateLabel = "08/11/2026",
            timeLabel = "14:00",
            merchantName = "Co.opmart",
            noteText = null,
            selectedWalletId = "w1",
            photoPath = ""
        )

        assertTrue(result is ReceiptSaveResult.Error)
        val errorMsg = (result as ReceiptSaveResult.Error).message
        assertTrue(errorMsg.contains("Số tiền"))
        assertTrue(txStore.savedItems.isEmpty())
    }

    @Test
    fun testValidationRejectsBlankTitle() = runBlocking {
        val testContext = TestContext()
        val txStore = FakeTransactionStore(testContext)
        val financeStore = FakeFinanceStore(testContext)

        val repo = ReceiptSaveRepository(txStore, financeStore, testContext)

        val result = repo.saveReceiptTransaction(
            draftId = 1003L,
            amount = 50000L,
            title = "   ",
            categoryName = "Ăn uống",
            dateLabel = "08/11/2026",
            timeLabel = "14:00",
            merchantName = null,
            noteText = null,
            selectedWalletId = "w1",
            photoPath = ""
        )

        assertTrue(result is ReceiptSaveResult.Error)
        val errorMsg = (result as ReceiptSaveResult.Error).message
        assertTrue(errorMsg.contains("Tên giao dịch"))
        assertTrue(txStore.savedItems.isEmpty())
    }

    @Test
    fun testValidationRejectsInvalidDateFormat() = runBlocking {
        val testContext = TestContext()
        val txStore = FakeTransactionStore(testContext)
        val financeStore = FakeFinanceStore(testContext)

        val repo = ReceiptSaveRepository(txStore, financeStore, testContext)

        val result = repo.saveReceiptTransaction(
            draftId = 1004L,
            amount = 50000L,
            title = "Hóa đơn siêu thị",
            categoryName = "Ăn uống",
            dateLabel = "31/02/2026", // Invalid Feb 31 date
            timeLabel = "14:00",
            merchantName = null,
            noteText = null,
            selectedWalletId = "w1",
            photoPath = ""
        )

        assertTrue(result is ReceiptSaveResult.Error)
        val errorMsg = (result as ReceiptSaveResult.Error).message
        assertTrue(errorMsg.contains("Ngày giao dịch"))
        assertTrue(txStore.savedItems.isEmpty())
    }

    @Test
    fun testValidationRejectsArchivedWallet() = runBlocking {
        val testContext = TestContext()
        val txStore = FakeTransactionStore(testContext)
        val financeStore = FakeFinanceStore(testContext)

        val repo = ReceiptSaveRepository(txStore, financeStore, testContext)

        val result = repo.saveReceiptTransaction(
            draftId = 1005L,
            amount = 50000L,
            title = "Hóa đơn siêu thị",
            categoryName = "Ăn uống",
            dateLabel = "08/11/2026",
            timeLabel = "14:00",
            merchantName = null,
            noteText = null,
            selectedWalletId = "w_archived", // Archived wallet
            photoPath = ""
        )

        assertTrue(result is ReceiptSaveResult.Error)
        val errorMsg = (result as ReceiptSaveResult.Error).message
        assertTrue(errorMsg.contains("bị lưu trữ") || errorMsg.contains("không tồn tại"))
        assertTrue(txStore.savedItems.isEmpty())
    }

    @Test
    fun testSimulatedWalletAssignmentFailureRollsBackSavedTransaction() = runBlocking {
        val testContext = TestContext()
        val txStore = FakeTransactionStore(testContext)
        val financeStore = FakeFinanceStore(testContext)
        financeStore.simulateAssignError = true

        val repo = ReceiptSaveRepository(txStore, financeStore, testContext)

        val result = repo.saveReceiptTransaction(
            draftId = 1006L,
            amount = 75000L,
            title = "Hóa đơn siêu thị",
            categoryName = "Ăn uống",
            dateLabel = "08/11/2026",
            timeLabel = "14:00",
            merchantName = null,
            noteText = null,
            selectedWalletId = "w1",
            photoPath = ""
        )

        assertTrue(result is ReceiptSaveResult.Error)
        val errorMsg = (result as ReceiptSaveResult.Error).message
        assertTrue(errorMsg.contains("Đã hủy lưu để bảo toàn dữ liệu"))
        // VERIFY 100% ATOMIC ROLLBACK: Transaction store has 0 saved items!
        assertTrue(txStore.savedItems.isEmpty())
    }

    @Test
    fun testRollbackFailureReportsExplicitWarningMessage() = runBlocking {
        val testContext = TestContext()
        val txStore = FakeTransactionStore(testContext)
        val financeStore = FakeFinanceStore(testContext)
        financeStore.simulateAssignError = true
        txStore.simulateDeleteError = true // Simulate delete/rollback failure

        val repo = ReceiptSaveRepository(txStore, financeStore, testContext)

        val result = repo.saveReceiptTransaction(
            draftId = 1007L,
            amount = 75000L,
            title = "Hóa đơn siêu thị",
            categoryName = "Ăn uống",
            dateLabel = "08/11/2026",
            timeLabel = "14:00",
            merchantName = null,
            noteText = null,
            selectedWalletId = "w1",
            photoPath = ""
        )

        assertTrue(result is ReceiptSaveResult.Error)
        val errorMsg = (result as ReceiptSaveResult.Error).message
        assertTrue("Error message must report explicit warning when rollback fails", errorMsg.contains("CẢNH BÁO"))
    }
}
