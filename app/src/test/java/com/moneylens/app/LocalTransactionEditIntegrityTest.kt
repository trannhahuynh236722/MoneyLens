package com.moneylens.app

import android.content.Context
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.FinanceWallet
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.RemoteTransactionState
import com.moneylens.app.data.TransactionSaveResult
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.data.WalletKind
import com.moneylens.app.data.walletBalance
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.form.FormSaveOutcome
import com.moneylens.app.ui.screens.transaction.form.MAX_LOCAL_TRANSACTION_AMOUNT
import com.moneylens.app.ui.screens.transaction.form.buildValidatedTransactionForSave
import com.moneylens.app.ui.screens.transaction.form.loadTransactionFormInitialState
import com.moneylens.app.ui.screens.transaction.form.saveLocalTransactionForm
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.io.File

class LocalTransactionEditIntegrityTest {

    private class FakeEditableTransactionStore(
        context: Context,
        initialItems: List<TransactionUi> = emptyList()
    ) : TransactionStore(context) {
        var saveCalls = 0
        var simulateError: String? = null

        init {
            loading = false
            transactions = initialItems
        }

        override suspend fun saveTransaction(item: TransactionUi): TransactionSaveResult {
            saveCalls++
            simulateError?.let { return TransactionSaveResult.Error(it) }
            if (loading) return TransactionSaveResult.Error("Đang tải dữ liệu giao dịch. Vui lòng thử lại.")
            if (error != null) return TransactionSaveResult.Error("Lỗi dữ liệu giao dịch: $error")
            if (item.amount <= 0 || (item.title.isBlank() && item.category.isBlank())) {
                return TransactionSaveResult.Error("Số tiền phải lớn hơn 0 và danh mục không rỗng.")
            }
            if (transactions.any { it.id != item.id && !item.idempotencyKey.isNullOrBlank() && it.idempotencyKey == item.idempotencyKey }) {
                return TransactionSaveResult.Conflict("Khóa giao dịch đã tồn tại.")
            }
            val existingById = transactions.find { it.id == item.id }
            if (existingById != null) {
                transactions = transactions.map { if (it.id == item.id) item else it }.sortedByDescending { it.id }
                return TransactionSaveResult.Updated(item)
            }
            val key = item.idempotencyKey
            if (!key.isNullOrBlank()) {
                transactions.find { it.idempotencyKey == key }?.let {
                    return TransactionSaveResult.AlreadyExists(it)
                }
            }
            transactions = (transactions + item).sortedByDescending { it.id }
            return TransactionSaveResult.Inserted(item)
        }
    }

    private class FakeEditableFinanceStore(
        context: Context,
        initialState: FinanceState
    ) : FinanceStore(context) {
        var assignCalls = 0
        var simulateAssignError: String? = null

        init {
            loading = false
            state = initialState
        }

        override suspend fun assignTransaction(transactionId: Long, walletId: String?): String? {
            assignCalls++
            simulateAssignError?.let { return it }
            if (transactionId <= 0) return "Giao dịch chưa hợp lệ."
            val validWallet = walletId == null || state.wallets.any {
                it.id == walletId && (!it.archived || state.assignments[transactionId] == walletId)
            }
            if (!validWallet) return "Ví đã được lưu trữ hoặc không còn tồn tại. Hãy chọn ví khác."
            state = state.copy(
                assignments = if (walletId == null) {
                    state.assignments - transactionId
                } else {
                    state.assignments + (transactionId to walletId)
                }
            )
            return null
        }
    }

    @Test
    fun `1_editNormalExpenseTransaction updates editable fields and preserves id time icon and merchant`() = runBlocking {
        val context = TestContext()
        val original = TransactionUi(
            id = 101L,
            title = "Cà phê sáng",
            category = "Ăn uống",
            amount = 35_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "10/11/2026",
            time = "08:15",
            merchant = "Highlands",
            iconKey = "restaurant",
            hasImage = false,
            note = "Cà phê sữa",
            idempotencyKey = null
        )
        val store = FakeEditableTransactionStore(context, listOf(original))
        val finance = FakeEditableFinanceStore(
            context,
            FinanceState(
                wallets = listOf(FinanceWallet("w1", "Tiền mặt", WalletKind.CASH, 500_000L)),
                assignments = mapOf(101L to "w1")
            )
        )

        val loaded = loadTransactionFormInitialState(101L, "", store.transactions, finance.state, "28/11/2026")
        assertFalse(loaded.missingTransaction)
        assertEquals("Cà phê sữa", loaded.note)

        val outcome = saveLocalTransactionForm(
            store = store,
            finance = finance,
            transactionId = 101L,
            draftId = 101L,
            title = "Cà phê chiều",
            amountText = "49000",
            category = "Mua sắm",
            type = TransactionTypeUi.EXPENSE,
            date = "11/11/2026",
            note = "Đổi ghi chú",
            recordTime = loaded.recordTime,
            recordIcon = loaded.recordIcon,
            selectedWalletId = loaded.selectedWalletId
        )

        assertTrue(outcome is FormSaveOutcome.Saved)
        assertEquals(1, store.transactions.size)
        val saved = store.transactions.single()
        assertEquals(101L, saved.id)
        assertEquals("Cà phê chiều", saved.title)
        assertEquals("Mua sắm", saved.category)
        assertEquals(49_000L, saved.amount)
        assertEquals(TransactionTypeUi.EXPENSE, saved.type)
        assertEquals("11/11/2026", saved.dateLabel)
        assertEquals("08:15", saved.time)
        assertEquals("restaurant", saved.iconKey)
        assertEquals("Highlands", saved.merchant)
        assertEquals("Đổi ghi chú", saved.note)
        assertEquals(451_000L, finance.state.walletBalance("w1", store.transactions))
    }

    @Test
    fun `2_editNormalIncomeTransaction preserves income type id time and updates wallet balance`() = runBlocking {
        val context = TestContext()
        val original = TransactionUi(
            id = 202L,
            title = "Lương tháng 11",
            category = "Thu nhập",
            amount = 15_000_000L,
            type = TransactionTypeUi.INCOME,
            dateLabel = "05/11/2026",
            time = "09:00",
            merchant = "Công ty ABC",
            iconKey = "payments",
            hasImage = false,
            note = "Lương cơ bản",
            idempotencyKey = null
        )
        val store = FakeEditableTransactionStore(context, listOf(original))
        val finance = FakeEditableFinanceStore(
            context,
            FinanceState(
                wallets = listOf(FinanceWallet("bank", "Ngân hàng", WalletKind.BANK, 1_000_000L)),
                assignments = mapOf(202L to "bank")
            )
        )

        val loaded = loadTransactionFormInitialState(202L, "", store.transactions, finance.state, "28/11/2026")
        assertEquals(TransactionTypeUi.INCOME, loaded.type)

        val outcome = saveLocalTransactionForm(
            store = store,
            finance = finance,
            transactionId = 202L,
            draftId = 202L,
            title = "Lương + thưởng tháng 11",
            amountText = "18500000",
            category = "Thu nhập",
            type = loaded.type,
            date = loaded.date,
            note = "Đã cộng thưởng",
            recordTime = loaded.recordTime,
            recordIcon = loaded.recordIcon,
            selectedWalletId = loaded.selectedWalletId
        )

        assertTrue(outcome is FormSaveOutcome.Saved)
        val saved = store.transactions.single()
        assertEquals(202L, saved.id)
        assertEquals(TransactionTypeUi.INCOME, saved.type)
        assertEquals(18_500_000L, saved.amount)
        assertEquals("09:00", saved.time)
        assertEquals("payments", saved.iconKey)
        assertEquals("Công ty ABC", saved.merchant)
        assertEquals("Đã cộng thưởng", saved.note)
        assertEquals(19_500_000L, finance.state.walletBalance("bank", store.transactions))
    }

    @Test
    fun `3_editReceiptTransaction preserves hasImage and keeps receipt file untouched on disk`() = runBlocking {
        val context = TestContext()
        val receiptDir = File(context.filesDir, "receipts").apply { mkdirs() }
        val receiptFile = File(receiptDir, "receipt_303.jpg")
        val originalBytes = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55)
        receiptFile.writeBytes(originalBytes)

        val original = TransactionUi(
            id = 303L,
            title = "Hóa đơn WinMart",
            category = "Ăn uống",
            amount = 245_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "15/11/2026",
            time = "18:40",
            merchant = "WinMart+",
            iconKey = "receipt",
            hasImage = true,
            note = "Mua đồ ăn tối",
            idempotencyKey = "draft_303"
        )
        val store = FakeEditableTransactionStore(context, listOf(original))
        val finance = FakeEditableFinanceStore(
            context,
            FinanceState(
                wallets = listOf(FinanceWallet("w1", "Tiền mặt", WalletKind.CASH, 1_000_000L)),
                assignments = mapOf(303L to "w1")
            )
        )

        val loaded = loadTransactionFormInitialState(303L, "", store.transactions, finance.state, "28/11/2026")
        assertTrue(loaded.hasImage)

        val outcome = saveLocalTransactionForm(
            store = store,
            finance = finance,
            transactionId = 303L,
            draftId = 303L,
            title = "Hóa đơn WinMart (đã sửa)",
            amountText = "250000",
            category = loaded.category,
            type = loaded.type,
            date = loaded.date,
            note = loaded.note,
            recordTime = loaded.recordTime,
            recordIcon = loaded.recordIcon,
            selectedWalletId = loaded.selectedWalletId
        )

        assertTrue(outcome is FormSaveOutcome.Saved)
        val saved = store.transactions.single()
        assertTrue(saved.hasImage)
        assertTrue(receiptFile.exists())
        assertArrayEquals(originalBytes, receiptFile.readBytes())
        assertEquals("WinMart+", saved.merchant)
        assertEquals("Mua đồ ăn tối", saved.note)
        assertEquals("draft_303", saved.idempotencyKey)
    }

    @Test
    fun `4_5_6_7_preservesMerchantNoteSeparation IdempotencyKey StableId And WalletAssociation`() = runBlocking {
        val context = TestContext()
        val original = TransactionUi(
            id = 555L,
            title = "Siêu thị Co.op",
            category = "Ăn uống",
            amount = 120_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "18/11/2026",
            time = "11:05",
            merchant = "Co.opmart Nguyễn Kiệm",
            iconKey = "shopping_cart",
            hasImage = true,
            note = "Ghi chú ban đầu",
            idempotencyKey = "draft_998877"
        )
        val archivedWallet = FinanceWallet("w_old", "Ví đã lưu trữ", WalletKind.CASH, 300_000L, archived = true)
        val activeWallet = FinanceWallet("w_new", "Ví hiện tại", WalletKind.BANK, 700_000L, archived = false)
        val store = FakeEditableTransactionStore(context, listOf(original))
        val finance = FakeEditableFinanceStore(
            context,
            FinanceState(
                wallets = listOf(archivedWallet, activeWallet),
                assignments = mapOf(555L to "w_old")
            )
        )

        val loaded = loadTransactionFormInitialState(555L, "", store.transactions, finance.state, "28/11/2026")
        assertEquals("Ghi chú ban đầu", loaded.note)
        assertEquals("w_old", loaded.selectedWalletId)

        // Edit note to blank while keeping same (even archived) wallet association
        val outcome = saveLocalTransactionForm(
            store = store,
            finance = finance,
            transactionId = 555L,
            draftId = 555L,
            title = "Siêu thị Co.opmart",
            amountText = "150000",
            category = "Ăn uống",
            type = TransactionTypeUi.EXPENSE,
            date = loaded.date,
            note = "   ",
            recordTime = loaded.recordTime,
            recordIcon = loaded.recordIcon,
            selectedWalletId = loaded.selectedWalletId
        )

        assertTrue(outcome is FormSaveOutcome.Saved)
        val saved = store.transactions.single()
        assertEquals(555L, saved.id)
        assertEquals("Co.opmart Nguyễn Kiệm", saved.merchant)
        assertNull(saved.note)
        assertEquals("draft_998877", saved.idempotencyKey)
        assertTrue(saved.hasImage)
        assertEquals("w_old", finance.state.assignments[555L])
        // Unchanged wallet assignment should not trigger unnecessary FinanceStore writes
        assertEquals(0, finance.assignCalls)
        assertEquals(150_000L, finance.state.walletBalance("w_old", store.transactions))

        // Legacy merchant-only record (note = null) keeps merchant separate from note when note isn't filled
        val legacy = TransactionUi(
            id = 42L,
            title = "Legacy",
            category = "Ăn uống",
            amount = 100_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "06/11/2026",
            time = "14:20",
            merchant = "original note",
            iconKey = "car"
        )
        val legacyLoad = loadTransactionFormInitialState(42L, "", listOf(legacy), FinanceState(), "28/11/2026")
        assertEquals("", legacyLoad.note)
        val legacyBuilt = buildValidatedTransactionForSave(
            transactionId = 42L,
            draftId = 42L,
            existingTransactions = listOf(legacy),
            title = legacyLoad.title,
            amountText = "200000",
            category = legacyLoad.category,
            type = legacyLoad.type,
            date = legacyLoad.date,
            note = legacyLoad.note,
            recordTime = legacyLoad.recordTime,
            recordIcon = legacyLoad.recordIcon
        )
        assertEquals(legacy.copy(amount = 200_000L), (legacyBuilt as com.moneylens.app.ui.screens.transaction.form.TransactionBuildResult.Valid).transaction)
    }

    @Test
    fun `8_missingTransactionId flags error and cannot create replacement or modify existing records`() = runBlocking {
        val context = TestContext()
        val existing = TransactionUi(
            id = 10L,
            title = "Hiện có",
            category = "Ăn uống",
            amount = 50_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "20/11/2026",
            time = "12:00",
            merchant = "Quán A",
            iconKey = "restaurant"
        )
        val store = FakeEditableTransactionStore(context, listOf(existing))
        val finance = FakeEditableFinanceStore(
            context,
            FinanceState(
                wallets = listOf(FinanceWallet("w1", "Ví", WalletKind.CASH, 200_000L)),
                assignments = mapOf(10L to "w1")
            )
        )

        val loaded = loadTransactionFormInitialState(99_999L, "", store.transactions, finance.state, "28/11/2026")
        assertTrue(loaded.missingTransaction)

        val outcome = saveLocalTransactionForm(
            store = store,
            finance = finance,
            transactionId = 99_999L,
            draftId = 99_999L,
            title = "Không được phép tạo",
            amountText = "99000",
            category = "Ăn uống",
            type = TransactionTypeUi.EXPENSE,
            date = "28/11/2026",
            note = "Bị thiếu ID",
            recordTime = "00:00",
            recordIcon = "restaurant",
            selectedWalletId = "w1"
        )

        assertTrue(outcome is FormSaveOutcome.MissingTransaction)
        assertEquals(0, store.saveCalls)
        assertEquals(0, finance.assignCalls)
        assertEquals(listOf(existing), store.transactions)
        assertEquals(mapOf(10L to "w1"), finance.state.assignments)
    }

    @Test
    fun `9_invalidAmountCategoryTitleOrDate causes zero writes and keeps store unchanged`() = runBlocking {
        val context = TestContext()
        val original = TransactionUi(
            id = 701L,
            title = "Mua sách",
            category = "Học tập",
            amount = 180_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "21/11/2026",
            time = "10:00",
            merchant = "Fahasa",
            iconKey = "school",
            hasImage = true,
            note = "Sách Kotlin",
            idempotencyKey = "draft_701"
        )
        val store = FakeEditableTransactionStore(context, listOf(original))
        val finance = FakeEditableFinanceStore(
            context,
            FinanceState(
                wallets = listOf(FinanceWallet("w1", "Ví", WalletKind.CASH, 500_000L)),
                assignments = mapOf(701L to "w1")
            )
        )

        val invalidCases = listOf(
            arrayOf("Mua sách", "0", "Học tập", "21/11/2026"),
            arrayOf("Mua sách", "-5000", "Học tập", "21/11/2026"),
            arrayOf("Mua sách", (MAX_LOCAL_TRANSACTION_AMOUNT + 1L).toString(), "Học tập", "21/11/2026"),
            arrayOf("Mua sách", "180000", "   ", "21/11/2026"),
            arrayOf("Mua sách", "180000", "Học tập", "31/02/2026"),
            arrayOf("Mua sách", "180000", "Học tập", "")
        )

        invalidCases.forEach { (title, amount, category, date) ->
            val outcome = saveLocalTransactionForm(
                store = store,
                finance = finance,
                transactionId = 701L,
                draftId = 701L,
                title = title,
                amountText = amount,
                category = category,
                type = TransactionTypeUi.EXPENSE,
                date = date,
                note = "Thay đổi lỗi",
                recordTime = "10:00",
                recordIcon = "school",
                selectedWalletId = "w1"
            )
            assertTrue("Expected ValidationError for ($title, $amount, $category, $date)", outcome is FormSaveOutcome.ValidationError)
        }

        assertEquals(0, store.saveCalls)
        assertEquals(0, finance.assignCalls)
        assertEquals(listOf(original), store.transactions)
        assertEquals(mapOf(701L to "w1"), finance.state.assignments)
    }

    @Test
    fun `10_doubleSaveDoesNotDuplicateTransactions`() = runBlocking {
        val context = TestContext()
        val original = TransactionUi(
            id = 801L,
            title = "Ăn trưa",
            category = "Ăn uống",
            amount = 45_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "22/11/2026",
            time = "12:15",
            merchant = "Cơm tấm",
            iconKey = "restaurant",
            hasImage = true,
            note = "Cơm sườn",
            idempotencyKey = "draft_801"
        )
        val store = FakeEditableTransactionStore(context, listOf(original))
        val finance = FakeEditableFinanceStore(
            context,
            FinanceState(
                wallets = listOf(FinanceWallet("w1", "Ví", WalletKind.CASH, 500_000L)),
                assignments = mapOf(801L to "w1")
            )
        )

        val first = saveLocalTransactionForm(
            store, finance, 801L, 801L, "Ăn trưa (đã sửa)", "55000", "Ăn uống",
            TransactionTypeUi.EXPENSE, "22/11/2026", "Thêm trứng", "12:15", "restaurant", "w1"
        )
        val second = saveLocalTransactionForm(
            store, finance, 801L, 801L, "Ăn trưa (đã sửa)", "55000", "Ăn uống",
            TransactionTypeUi.EXPENSE, "22/11/2026", "Thêm trứng", "12:15", "restaurant", "w1"
        )

        assertTrue(first is FormSaveOutcome.Saved)
        assertTrue(second is FormSaveOutcome.Saved)
        assertEquals(1, store.transactions.size)
        assertEquals(801L, store.transactions.single().id)
        assertEquals(55_000L, store.transactions.single().amount)
        assertEquals("draft_801", store.transactions.single().idempotencyKey)
    }

    @Test
    fun `11_existingTransactionUnchangedAfterFailedSaveAndPartialSuccessReportsWalletError`() = runBlocking {
        val context = TestContext()
        val original = TransactionUi(
            id = 901L,
            title = "Gửi xe",
            category = "Di chuyển",
            amount = 10_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "23/11/2026",
            time = "17:00",
            merchant = "Bãi xe",
            iconKey = "car",
            hasImage = false,
            note = "Vé ngày",
            idempotencyKey = null
        )
        val store = FakeEditableTransactionStore(context, listOf(original)).apply {
            simulateError = "Không thể cập nhật giao dịch vào bộ nhớ."
        }
        val finance = FakeEditableFinanceStore(
            context,
            FinanceState(
                wallets = listOf(
                    FinanceWallet("w1", "Ví 1", WalletKind.CASH, 100_000L),
                    FinanceWallet("w2", "Ví 2", WalletKind.BANK, 200_000L)
                ),
                assignments = mapOf(901L to "w1")
            )
        )

        val failedOutcome = saveLocalTransactionForm(
            store, finance, 901L, 901L, "Gửi xe mới", "15000", "Di chuyển",
            TransactionTypeUi.EXPENSE, "23/11/2026", "Đổi ghi chú", "17:00", "car", "w2"
        )

        assertTrue(failedOutcome is FormSaveOutcome.StorageError)
        assertEquals(listOf(original), store.transactions)
        assertEquals(mapOf(901L to "w1"), finance.state.assignments)
        assertEquals(0, finance.assignCalls)

        // When TransactionStore succeeds but wallet change fails, partial success is reported explicitly
        store.simulateError = null
        finance.simulateAssignError = "Lỗi ghi FinanceStore"
        val partialOutcome = saveLocalTransactionForm(
            store, finance, 901L, 901L, "Gửi xe mới", "15000", "Di chuyển",
            TransactionTypeUi.EXPENSE, "23/11/2026", "Đổi ghi chú", "17:00", "car", "w2"
        )
        assertTrue(partialOutcome is FormSaveOutcome.PartialSuccessWalletFailed)
        assertEquals(15_000L, store.transactions.single().amount)
        assertEquals("w1", finance.state.assignments[901L])
    }

    @Test
    fun `12_localEditHasZeroDependencyOnRemoteBackendAndTriggersNoRemoteCalls`() = runBlocking {
        var remoteCallCount = 0
        val spyApi = object : TransactionApi {
            override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> {
                remoteCallCount++
                error("Remote API must not be called")
            }
            override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> {
                remoteCallCount++
                error("Remote API must not be called")
            }
            override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> {
                remoteCallCount++
                error("Remote API must not be called")
            }
            override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto): Response<TransactionDto> {
                remoteCallCount++
                error("Remote API must not be called")
            }
            override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> {
                remoteCallCount++
                error("Remote API must not be called")
            }
        }
        val remoteRepo = RemoteTransactionRepository(spyApi) {
            AuthSessionSnapshot("test-token", "7", Long.MAX_VALUE)
        }

        val context = TestContext()
        val original = TransactionUi(
            id = 950L,
            title = "Chi tiêu nội bộ",
            category = "Ăn uống",
            amount = 40_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "25/11/2026",
            time = "19:00",
            merchant = "Quán B",
            iconKey = "restaurant"
        )
        val store = FakeEditableTransactionStore(context, listOf(original))
        val finance = FakeEditableFinanceStore(context, FinanceState())

        val outcome = saveLocalTransactionForm(
            store, finance, 950L, 950L, "Chi tiêu đã sửa", "60000", "Ăn uống",
            TransactionTypeUi.EXPENSE, "25/11/2026", "Chỉ cục bộ", "19:00", "restaurant", null
        )

        assertTrue(outcome is FormSaveOutcome.Saved)
        assertEquals(0, remoteCallCount)
        assertEquals(RemoteTransactionState.Idle, remoteRepo.state)

        // Verify coordinator class has no dependency references to remote repositories or API clients
        val coordinatorClass = Class.forName("com.moneylens.app.ui.screens.transaction.form.TransactionFormCoordinatorKt")
        val remoteTypes = setOf(
            RemoteTransactionRepository::class.java,
            TransactionApi::class.java,
            ApiClient::class.java
        )
        coordinatorClass.declaredMethods.forEach { method ->
            assertFalse(
                "Method ${method.name} must not depend on remote types",
                method.parameterTypes.any { it in remoteTypes }
            )
        }
    }
}
