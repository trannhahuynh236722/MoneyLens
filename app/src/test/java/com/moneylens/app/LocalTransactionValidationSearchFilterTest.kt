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
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import com.moneylens.app.data.walletBalance
import com.moneylens.app.ui.screens.transaction.TransactionPeriodFilter
import com.moneylens.app.ui.screens.transaction.TransactionSortOption
import com.moneylens.app.ui.screens.transaction.TransactionTypeFilter
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.form.FormSaveOutcome
import com.moneylens.app.ui.screens.transaction.form.MAX_LOCAL_TRANSACTION_AMOUNT
import com.moneylens.app.ui.screens.transaction.form.saveLocalTransactionForm
import com.moneylens.app.ui.screens.transaction.queryLocalTransactions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.time.LocalDate

class LocalTransactionValidationSearchFilterTest {

    private class FakeTransactionStore(
        context: Context,
        initialItems: List<TransactionUi> = emptyList()
    ) : TransactionStore(context) {
        var saveCalls = 0

        init {
            loading = false
            transactions = initialItems
        }

        override suspend fun saveTransaction(item: TransactionUi): TransactionSaveResult {
            saveCalls++
            if (loading || error != null) return TransactionSaveResult.Error("Not ready")
            if (item.amount <= 0 || (item.title.isBlank() && item.category.isBlank())) return TransactionSaveResult.Error("Invalid")
            val existing = transactions.find { it.id == item.id }
            if (existing != null) {
                transactions = transactions.map { if (it.id == item.id) item else it }.sortedByDescending { it.id }
                return TransactionSaveResult.Updated(item)
            }
            transactions = (transactions + item).sortedByDescending { it.id }
            return TransactionSaveResult.Inserted(item)
        }
    }

    private class FakeFinanceStore(
        context: Context,
        initialState: FinanceState
    ) : FinanceStore(context) {
        var assignCalls = 0

        init {
            loading = false
            state = initialState
        }

        override suspend fun assignTransaction(transactionId: Long, walletId: String?): String? {
            assignCalls++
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

    private val sampleLedger = listOf(
        TransactionUi(
            id = 1L,
            title = "Lương tháng 11",
            category = "Thu nhập",
            amount = 20_000_000L,
            type = TransactionTypeUi.INCOME,
            dateLabel = "05/11/2026",
            time = "09:00",
            merchant = "Công ty Công Nghệ Việt",
            iconKey = "payments",
            note = "Chuyển khoản đợt 1"
        ),
        TransactionUi(
            id = 2L,
            title = "Cà phê sáng",
            category = "Ăn uống",
            amount = 45_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "20/11/2026",
            time = "08:15",
            merchant = "Highlands Nguyễn Huệ",
            iconKey = "restaurant",
            note = "Bạc xỉu ít đường"
        ),
        TransactionUi(
            id = 3L,
            title = "Ăn tối cùng gia đình",
            category = "Ăn uống",
            amount = 385_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "20/11/2026",
            time = "19:30",
            merchant = "Nhà hàng Phở Đêm",
            iconKey = "restaurant",
            hasImage = true,
            note = "Kỷ niệm cuối tuần"
        ),
        TransactionUi(
            id = 4L,
            title = "Đổ xăng",
            category = "Di chuyển",
            amount = 85_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "15/10/2026",
            time = "17:45",
            merchant = "Petrolimex",
            iconKey = "car",
            note = "Đầy bình"
        ),
        TransactionUi(
            id = 5L,
            title = "Thưởng dự án",
            category = "Thu nhập",
            amount = 3_500_000L,
            type = TransactionTypeUi.INCOME,
            dateLabel = "10/02/2026",
            time = "14:00",
            merchant = "Khách hàng",
            iconKey = "payments",
            note = "Hoàn thành sprint"
        ),
        TransactionUi(
            id = 6L,
            title = "Giao dịch cũ lỗi ngày",
            category = "Khác",
            amount = 12_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "31/02/2025",
            time = "bad-time",
            merchant = null,
            iconKey = "other",
            note = "Legacy date"
        )
    )

    @Test
    fun `1_2_validIncomeAndExpenseCreation persistWithWalletAssignment`() = runBlocking {
        val context = TestContext()
        val store = FakeTransactionStore(context)
        val finance = FakeFinanceStore(
            context,
            FinanceState(wallets = listOf(FinanceWallet("w1", "Ví chính", WalletKind.CASH, 1_000_000L)))
        )

        val incomeOutcome = saveLocalTransactionForm(
            store, finance, null, 1001L, "Tiền thưởng", "500000", "Thu nhập",
            TransactionTypeUi.INCOME, "28/11/2026", "Quý 4", "09:00", "payments", "w1"
        )
        val expenseOutcome = saveLocalTransactionForm(
            store, finance, null, 1002L, "Ăn trưa", "65000", "Ăn uống",
            TransactionTypeUi.EXPENSE, "28/11/2026", "Cơm văn phòng", "12:15", "restaurant", "w1"
        )

        assertTrue(incomeOutcome is FormSaveOutcome.Saved)
        assertTrue(expenseOutcome is FormSaveOutcome.Saved)
        assertEquals(2, store.transactions.size)
        assertEquals(TransactionTypeUi.INCOME, store.transactions.find { it.id == 1001L }!!.type)
        assertEquals(TransactionTypeUi.EXPENSE, store.transactions.find { it.id == 1002L }!!.type)
        assertEquals(1_435_000L, finance.state.walletBalance("w1", store.transactions))
    }

    @Test
    fun `3_4_5_7_invalidAmountsOverflowBlankFieldsAndMissingIdCauseZeroWritesAndNoWalletMutation`() = runBlocking {
        val context = TestContext()
        val existing = sampleLedger.first()
        val store = FakeTransactionStore(context, listOf(existing))
        val finance = FakeFinanceStore(
            context,
            FinanceState(
                wallets = listOf(FinanceWallet("w1", "Ví", WalletKind.CASH, 1_000_000L)),
                assignments = mapOf(existing.id to "w1")
            )
        )

        val badCreationInputs = listOf(
            Triple("Hợp lệ", "0", "Ăn uống"),
            Triple("Hợp lệ", "-100", "Ăn uống"),
            Triple("Hợp lệ", (MAX_LOCAL_TRANSACTION_AMOUNT + 1L).toString(), "Ăn uống"),
            Triple("Hợp lệ", Long.MAX_VALUE.toString(), "Ăn uống"),
            Triple("Hợp lệ", "999999999999999999999999", "Ăn uống"),
            Triple("Hợp lệ", "12abc", "Ăn uống"),
            Triple("Hợp lệ", "10.5", "Ăn uống"),
            Triple("Hợp lệ", "50000", "   ")
        )
        badCreationInputs.forEach { (title, amount, cat) ->
            val outcome = saveLocalTransactionForm(
                store, finance, null, 2001L, title, amount, cat,
                TransactionTypeUi.EXPENSE, "28/11/2026", "", "10:00", "restaurant", "w1"
            )
            assertTrue("Expected ValidationError for $title/$amount/$cat", outcome is FormSaveOutcome.ValidationError)
        }

        val missingOutcome = saveLocalTransactionForm(
            store, finance, 999_999L, 999_999L, "Không tồn tại", "50000", "Ăn uống",
            TransactionTypeUi.EXPENSE, "28/11/2026", "", "10:00", "restaurant", "w1"
        )
        assertTrue(missingOutcome is FormSaveOutcome.MissingTransaction)

        assertEquals(0, store.saveCalls)
        assertEquals(0, finance.assignCalls)
        assertEquals(listOf(existing), store.transactions)
        assertEquals(mapOf(existing.id to "w1"), finance.state.assignments)
    }

    @Test
    fun `6_8_existingEditAndRepeatedSavePreventDuplicatesAndKeepMerchantNoteSeparate`() = runBlocking {
        val context = TestContext()
        val store = FakeTransactionStore(context)
        val finance = FakeFinanceStore(
            context,
            FinanceState(wallets = listOf(FinanceWallet("w1", "Ví", WalletKind.CASH, 500_000L)))
        )

        // Repeated save on creation with same draftId creates only 1 record
        assertTrue(
            saveLocalTransactionForm(
                store, finance, null, 3001L, "Mua sách", "120000", "Học tập",
                TransactionTypeUi.EXPENSE, "28/11/2026", "Sách Kotlin", "10:00", "study", "w1"
            ) is FormSaveOutcome.Saved
        )
        assertTrue(
            saveLocalTransactionForm(
                store, finance, null, 3001L, "Mua sách", "120000", "Học tập",
                TransactionTypeUi.EXPENSE, "28/11/2026", "Sách Kotlin", "10:00", "study", "w1"
            ) is FormSaveOutcome.Saved
        )
        assertEquals(1, store.transactions.size)

        // Edit existing record with merchant & note keeps them separate
        val receipt = TransactionUi(
            id = 3002L,
            title = "Siêu thị",
            category = "Mua sắm",
            amount = 200_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "28/11/2026",
            time = "16:20",
            merchant = "WinMart",
            iconKey = "bag",
            hasImage = true,
            note = "Ghi chú cũ",
            idempotencyKey = "draft_3002"
        )
        store.save(receipt)
        finance.assignTransaction(3002L, "w1")
        val beforeAssignCalls = finance.assignCalls

        val editOutcome = saveLocalTransactionForm(
            store, finance, 3002L, 3002L, "Siêu thị (sửa)", "210000", "Mua sắm",
            TransactionTypeUi.EXPENSE, "28/11/2026", "Ghi chú mới", "16:20", "bag", "w1"
        )
        assertTrue(editOutcome is FormSaveOutcome.Saved)
        val updated = store.transactions.find { it.id == 3002L }!!
        assertEquals("WinMart", updated.merchant)
        assertEquals("Ghi chú mới", updated.note)
        assertTrue(updated.hasImage)
        assertEquals("draft_3002", updated.idempotencyKey)
        assertEquals(beforeAssignCalls, finance.assignCalls)
    }

    @Test
    fun `9_10_11_12_13_searchCoversTitleCategoryMerchantNoteAndVietnameseAccents`() {
        // 9. Search by title with whitespace & mixed case
        assertEquals(listOf(2L), queryLocalTransactions(sampleLedger, query = "  cà PHÊ  ").map { it.id })

        // 10. Search by category (accent-insensitive)
        assertEquals(listOf(3L, 2L), queryLocalTransactions(sampleLedger, query = "an uong").map { it.id })

        // 11. Search by merchant
        assertEquals(listOf(4L), queryLocalTransactions(sampleLedger, query = "petrolimex").map { it.id })
        assertEquals(listOf(1L), queryLocalTransactions(sampleLedger, query = "cong nghe viet").map { it.id })

        // 12. Search by detailed note
        assertEquals(listOf(2L), queryLocalTransactions(sampleLedger, query = "bac xiu").map { it.id })
        assertEquals(listOf(5L), queryLocalTransactions(sampleLedger, query = "sprint").map { it.id })

        // 13. Vietnamese 'đ'/'Đ' and formatted numeric amount search
        assertEquals(listOf(4L), queryLocalTransactions(sampleLedger, query = "do xang").map { it.id })
        assertEquals(listOf(3L, 4L), queryLocalTransactions(sampleLedger, query = "85.000").map { it.id })
        assertEquals(listOf(2L), queryLocalTransactions(sampleLedger, query = "45.000").map { it.id })
        // Mixed text+digits must not match unrelated amounts
        assertTrue(queryLocalTransactions(sampleLedger, query = "Grab 85").isEmpty())
    }

    @Test
    fun `14_15_typePeriodAndCombinedFiltersWorkPredictably`() {
        val refDate = LocalDate.of(2026, 11, 28)

        // Income / Expense filters across ALL time
        assertEquals(listOf(1L, 5L), queryLocalTransactions(sampleLedger, typeFilter = TransactionTypeFilter.INCOME, referenceDate = refDate).map { it.id })
        assertEquals(listOf(3L, 2L, 4L, 6L), queryLocalTransactions(sampleLedger, typeFilter = TransactionTypeFilter.EXPENSE, referenceDate = refDate).map { it.id })

        // Period filters (MONTH / QUARTER / YEAR) ignore invalid legacy dates without crashing
        assertEquals(listOf(3L, 2L, 1L), queryLocalTransactions(sampleLedger, periodFilter = TransactionPeriodFilter.MONTH, referenceDate = refDate).map { it.id })
        assertEquals(listOf(3L, 2L, 1L, 4L), queryLocalTransactions(sampleLedger, periodFilter = TransactionPeriodFilter.QUARTER, referenceDate = refDate).map { it.id })
        assertEquals(listOf(3L, 2L, 1L, 4L, 5L), queryLocalTransactions(sampleLedger, periodFilter = TransactionPeriodFilter.YEAR, referenceDate = refDate).map { it.id })

        // Combined: query + category + type + period + sort
        val combined = queryLocalTransactions(
            transactions = sampleLedger,
            query = "pho dem",
            category = "Ăn uống",
            typeFilter = TransactionTypeFilter.EXPENSE,
            periodFilter = TransactionPeriodFilter.MONTH,
            sortOption = TransactionSortOption.AMOUNT_DESC,
            referenceDate = refDate
        )
        assertEquals(listOf(3L), combined.map { it.id })
    }

    @Test
    fun `16_stableDateTimeOrderingHandlesSameDayTimesAndInvalidLegacyDates`() {
        // Same date 20/11/2026: id=3 is 19:30, id=2 is 08:15; invalid date id=6 sits safely at the end
        val newest = queryLocalTransactions(sampleLedger, sortOption = TransactionSortOption.NEWEST)
        assertEquals(listOf(3L, 2L, 1L, 4L, 5L, 6L), newest.map { it.id })

        val oldest = queryLocalTransactions(sampleLedger, sortOption = TransactionSortOption.OLDEST)
        assertEquals(listOf(5L, 4L, 1L, 2L, 3L, 6L), oldest.map { it.id })

        val amountAsc = queryLocalTransactions(sampleLedger, sortOption = TransactionSortOption.AMOUNT_ASC)
        assertEquals(listOf(6L, 2L, 4L, 3L, 5L, 1L), amountAsc.map { it.id })

        val amountDesc = queryLocalTransactions(sampleLedger, sortOption = TransactionSortOption.AMOUNT_DESC)
        assertEquals(listOf(1L, 5L, 3L, 4L, 2L, 6L), amountDesc.map { it.id })

        // Same date & same time deterministic tie-breaking by ID
        val ties = listOf(
            TransactionUi(10L, "A", "Ăn uống", 50_000L, TransactionTypeUi.EXPENSE, "25/11/2026", "12:00", iconKey = "restaurant"),
            TransactionUi(20L, "B", "Ăn uống", 50_000L, TransactionTypeUi.EXPENSE, "25/11/2026", "12:00", iconKey = "restaurant")
        )
        assertEquals(listOf(20L, 10L), queryLocalTransactions(ties, sortOption = TransactionSortOption.NEWEST).map { it.id })
        assertEquals(listOf(10L, 20L), queryLocalTransactions(ties, sortOption = TransactionSortOption.OLDEST).map { it.id })
    }

    @Test
    fun `17_18_19_20_emptyStatesNoMutationAndZeroBackendCalls`() {
        val snapshot = sampleLedger.toList()
        assertTrue(queryLocalTransactions(emptyList()).isEmpty())
        assertTrue(queryLocalTransactions(sampleLedger, query = "khong-ton-tai").isEmpty())
        assertEquals(snapshot, sampleLedger)

        var remoteCalls = 0
        val spyApi = object : TransactionApi {
            override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> {
                remoteCalls++; error("No remote call")
            }
            override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> {
                remoteCalls++; error("No remote call")
            }
            override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> {
                remoteCalls++; error("No remote call")
            }
            override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto): Response<TransactionDto> {
                remoteCalls++; error("No remote call")
            }
            override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> {
                remoteCalls++; error("No remote call")
            }
        }
        val remoteRepo = RemoteTransactionRepository(spyApi) {
            AuthSessionSnapshot("token", "7", Long.MAX_VALUE)
        }

        queryLocalTransactions(sampleLedger, query = "highlands")
        assertEquals(0, remoteCalls)
        assertEquals(RemoteTransactionState.Idle, remoteRepo.state)

        val queryEngineClass = Class.forName("com.moneylens.app.ui.screens.transaction.TransactionQueryEngineKt")
        val remoteTypes = setOf(
            RemoteTransactionRepository::class.java,
            TransactionApi::class.java,
            ApiClient::class.java
        )
        queryEngineClass.declaredMethods.forEach { method ->
            assertFalse(
                "Query method ${method.name} must not depend on remote types",
                method.parameterTypes.any { it in remoteTypes }
            )
        }
    }
}
