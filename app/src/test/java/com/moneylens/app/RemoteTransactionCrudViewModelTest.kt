package com.moneylens.app

import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.TransactionOperationResult
import com.moneylens.app.data.TransactionRequest
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import com.moneylens.app.ui.screens.transaction.remote.RemoteDetailUiState
import com.moneylens.app.ui.screens.transaction.remote.RemoteMutationUiState
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionCrudViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDateTime

class RemoteTransactionCrudViewModelTest {

    private val sessionA = AuthSessionSnapshot("token-user-a", "user-101", Long.MAX_VALUE)
    private var currentSession: AuthSessionSnapshot? = sessionA

    private val sampleTx = TransactionDto(
        105L, 3L, "EXPENSE", "Cơm trưa văn phòng", BigDecimal("45000.50"),
        "Quán Cơm Ngon", "2026-11-20T12:00:00", "Ăn cùng bạn", "MANUAL"
    )

    private val sampleScanTx = TransactionDto(
        205L, 3L, "EXPENSE", "Hóa đơn Co.opmart", BigDecimal("350000.00"),
        "Co.opmart", "2026-11-20T15:30:00", "Quét hóa đơn", "RECEIPT_SCAN"
    )

    inner class FakeTransactionCrudApi : TransactionApi {
        var getTransactionsCallCount = 0
        var getDetailCallCount = 0
        var createCallCount = 0
        var updateCallCount = 0
        var deleteCallCount = 0

        var getDetailHandler: suspend (String, Long) -> Response<TransactionDto> = { _, _ ->
            Response.success(sampleTx)
        }
        var createHandler: suspend (String, CreateTransactionDto) -> Response<TransactionDto> = { _, _ ->
            Response.success(sampleTx)
        }
        var updateHandler: suspend (String, Long, UpdateTransactionDto) -> Response<TransactionDto> = { _, _, _ ->
            Response.success(sampleTx)
        }
        var deleteHandler: suspend (String, Long) -> Response<Unit> = { _, _ ->
            Response.success(204, Unit)
        }

        override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> {
            getTransactionsCallCount++
            return Response.success(emptyList())
        }

        override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> {
            getDetailCallCount++
            return getDetailHandler(authorization, id)
        }

        override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> {
            createCallCount++
            return createHandler(authorization, request)
        }

        override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto): Response<TransactionDto> {
            updateCallCount++
            return updateHandler(authorization, id, request)
        }

        override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> {
            deleteCallCount++
            return deleteHandler(authorization, id)
        }
    }

    private val validRequest = TransactionRequest(
        transactionType = "EXPENSE",
        title = "Cơm trưa",
        amount = BigDecimal("45000.50"),
        transactionDate = LocalDateTime.of(2026, 11, 20, 12, 0, 0),
        categoryId = 3L,
        note = "Ăn cùng bạn"
    )

    @After
    fun tearDown() {
        AuthSessionStore.clear()
    }

    // --- DETAIL TESTS ---

    @Test
    fun loadDetailSuccessUpdatesStateWithTransaction() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(105L)
        delay(100)

        val state = viewModel.detailState.value
        assertTrue(state is RemoteDetailUiState.Success)
        val success = state as RemoteDetailUiState.Success
        assertEquals(105L, success.transaction.transactionId)
        assertEquals("Cơm trưa văn phòng", success.transaction.title)
        assertEquals(BigDecimal("45000.50"), success.transaction.amount)
        assertEquals("MANUAL", success.transaction.sourceType)
        assertEquals(1, fakeApi.getDetailCallCount)
    }

    @Test
    fun loadDetailNotFoundUpdatesStateWithNotFound() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        fakeApi.getDetailHandler = { _, _ ->
            Response.error(404, "Not Found".toResponseBody())
        }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(999L)
        delay(100)

        assertEquals(RemoteDetailUiState.NotFound, viewModel.detailState.value)
        assertEquals(1, fakeApi.getDetailCallCount)

        // Non-positive ID should not even call API
        viewModel.loadDetail(0L)
        assertEquals(RemoteDetailUiState.NotFound, viewModel.detailState.value)
        assertEquals(1, fakeApi.getDetailCallCount)
    }

    @Test
    fun loadDetailNetworkErrorUpdatesStateWithNetworkError() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        fakeApi.getDetailHandler = { _, _ -> throw IOException("Network unreachable") }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(105L)
        delay(100)

        assertEquals(RemoteDetailUiState.NetworkError, viewModel.detailState.value)
    }

    @Test
    fun loadDetailAuthenticationRequiredWhenNotLoggedIn() = runBlocking {
        currentSession = null
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(105L)
        assertEquals(RemoteDetailUiState.AuthenticationRequired, viewModel.detailState.value)
        assertEquals(0, fakeApi.getDetailCallCount)
    }

    // --- CREATE TESTS ---

    @Test
    fun createTransactionSuccessExecutesExactlyOnce() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        var successCallbackCalled = false
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.createTransaction(validRequest) {
            successCallbackCalled = true
        }
        delay(100)

        assertTrue(viewModel.mutationState.value is RemoteMutationUiState.Success)
        assertTrue(successCallbackCalled)
        assertEquals(1, fakeApi.createCallCount)
    }

    @Test
    fun createTransactionValidationRejection() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        // Blank title triggers validation error
        val invalidReq = validRequest.copy(title = "   ")
        viewModel.createTransaction(invalidReq)
        delay(100)

        assertTrue(viewModel.mutationState.value is RemoteMutationUiState.ValidationError)
        assertEquals(0, fakeApi.createCallCount)
    }

    @Test
    fun createTransactionTimeoutDoesNotAutoRetry() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        fakeApi.createHandler = { _, _ -> throw IOException("Read timed out") }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.createTransaction(validRequest)
        delay(100)

        val state = viewModel.mutationState.value
        assertTrue(state is RemoteMutationUiState.NetworkError)
        assertTrue((state as RemoteMutationUiState.NetworkError).isCreate)
        // Critical: Must NOT retry automatically; call count must be exactly 1
        assertEquals(1, fakeApi.createCallCount)
    }

    // --- UPDATE TESTS ---

    @Test
    fun updateTransactionSuccessSendsExpectedFields() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        var capturedDto: UpdateTransactionDto? = null
        var capturedId: Long? = null
        fakeApi.updateHandler = { _, id, dto ->
            capturedId = id
            capturedDto = dto
            Response.success(sampleTx)
        }
        var successCallbackCalled = false
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(105L)
        delay(50)
        assertTrue(viewModel.detailState.value is RemoteDetailUiState.Success)

        viewModel.updateTransaction(105L, "MANUAL", validRequest) {
            successCallbackCalled = true
        }
        delay(100)

        assertTrue(viewModel.mutationState.value is RemoteMutationUiState.Success)
        assertTrue(successCallbackCalled)
        assertEquals(105L, capturedId)
        assertNotNull(capturedDto)
        assertEquals("Cơm trưa", capturedDto?.title)
        assertEquals(BigDecimal("45000.50"), capturedDto?.amount)
        assertEquals("EXPENSE", capturedDto?.transactionType)
        assertEquals(1, fakeApi.updateCallCount)
    }

    @Test
    fun updateTransactionNonManualEditRejectedWithoutCallingApi() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        // RECEIPT_SCAN cannot be edited via manual PUT
        viewModel.updateTransaction(205L, "RECEIPT_SCAN", validRequest)
        delay(50)

        assertEquals(RemoteMutationUiState.NonManualEditRejected, viewModel.mutationState.value)
        assertEquals(0, fakeApi.updateCallCount)

        // PRODUCT_SCAN cannot be edited
        viewModel.updateTransaction(206L, "PRODUCT_SCAN", validRequest)
        delay(50)

        assertEquals(RemoteMutationUiState.NonManualEditRejected, viewModel.mutationState.value)
        assertEquals(0, fakeApi.updateCallCount)
    }

    @Test
    fun updateTransactionRejectsWhenSourceTypeIsNull() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.updateTransaction(105L, null, validRequest)
        assertEquals(RemoteMutationUiState.NonManualEditRejected, viewModel.mutationState.value)
        assertEquals(0, fakeApi.updateCallCount)
    }

    @Test
    fun updateTransactionSucceedsWhenLoadedDetailIsManual() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(105L)
        delay(50)
        assertTrue(viewModel.detailState.value is RemoteDetailUiState.Success)

        viewModel.updateTransaction(105L, "MANUAL", validRequest)
        delay(50)
        assertTrue(viewModel.mutationState.value is RemoteMutationUiState.Success)
        assertEquals(1, fakeApi.updateCallCount)
    }

    @Test
    fun updateTransactionRejectsWhenLoadedDetailIsNotManual() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        fakeApi.getDetailHandler = { _, _ -> Response.success(sampleScanTx) }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(205L)
        delay(50)
        assertTrue(viewModel.detailState.value is RemoteDetailUiState.Success)

        viewModel.updateTransaction(205L, "MANUAL", validRequest)
        assertEquals(RemoteMutationUiState.NonManualEditRejected, viewModel.mutationState.value)
        assertEquals(0, fakeApi.updateCallCount)
    }

    @Test
    fun updateTransactionRejectsWhenDetailNotFound() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        fakeApi.getDetailHandler = { _, _ -> Response.error(404, "Not Found".toResponseBody()) }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(999L)
        delay(50)
        assertEquals(RemoteDetailUiState.NotFound, viewModel.detailState.value)

        viewModel.updateTransaction(999L, "MANUAL", validRequest)
        assertEquals(RemoteMutationUiState.NotFound, viewModel.mutationState.value)
        assertEquals(0, fakeApi.updateCallCount)
    }

    @Test
    fun updateTransactionRejectsPutBeforeGet() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        // Attempt to update before any GET/loadDetail has completed
        viewModel.updateTransaction(105L, "MANUAL", validRequest)
        delay(50)

        assertEquals(RemoteMutationUiState.NotFound, viewModel.mutationState.value)
        assertEquals(0, fakeApi.updateCallCount)
    }

    @Test
    fun updateTransactionRejectsPutWhileLoading() = runBlocking {
        val slowDeferred = CompletableDeferred<Unit>()
        val fakeApi = FakeTransactionCrudApi()
        fakeApi.getDetailHandler = { _, _ ->
            slowDeferred.await()
            Response.success(sampleTx)
        }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(105L)
        delay(10)
        assertEquals(RemoteDetailUiState.Loading, viewModel.detailState.value)

        // Attempt PUT while still loading
        viewModel.updateTransaction(105L, "MANUAL", validRequest)
        delay(50)

        assertEquals(RemoteMutationUiState.NotFound, viewModel.mutationState.value)
        assertEquals(0, fakeApi.updateCallCount)

        slowDeferred.complete(Unit)
        Unit
    }

    @Test
    fun updateTransactionRejectsPutWithMismatchedId() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(105L)
        delay(50)
        assertTrue(viewModel.detailState.value is RemoteDetailUiState.Success)

        // Attempt to update id 106L when loaded detail is 105L
        viewModel.updateTransaction(106L, "MANUAL", validRequest)
        delay(50)

        assertEquals(RemoteMutationUiState.NotFound, viewModel.mutationState.value)
        assertEquals(0, fakeApi.updateCallCount)
    }

    @Test
    fun updateTransactionRejectsPutAfterSessionChanged() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(105L)
        delay(50)
        assertTrue(viewModel.detailState.value is RemoteDetailUiState.Success)

        // Switch session to user B and verify detailState reflects SessionChanged
        currentSession = AuthSessionSnapshot("token-user-b", "user-b", Long.MAX_VALUE)
        viewModel.checkSession()
        assertEquals(RemoteDetailUiState.SessionChanged, viewModel.detailState.value)

        viewModel.updateTransaction(105L, "MANUAL", validRequest)
        delay(50)

        assertEquals(RemoteMutationUiState.AuthenticationRequired, viewModel.mutationState.value)
        assertEquals(0, fakeApi.updateCallCount)
    }

    @Test
    fun updateTransactionRefreshesDetailStateWithServerResponse() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val updatedDto = sampleTx.copy(title = "Cơm trưa cập nhật mới", amount = BigDecimal("55000.00"))
        fakeApi.updateHandler = { _, _, _ ->
            fakeApi.getDetailHandler = { _, _ -> Response.success(updatedDto) }
            Response.success(updatedDto)
        }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(105L)
        delay(50)

        viewModel.updateTransaction(105L, "MANUAL", validRequest)
        delay(50)

        val detail = viewModel.detailState.value
        assertTrue(detail is RemoteDetailUiState.Success)
        assertEquals("Cơm trưa cập nhật mới", (detail as RemoteDetailUiState.Success).transaction.title)
        assertEquals(BigDecimal("55000.00"), detail.transaction.amount)
    }

    // --- CONSECUTIVE CALLS (DOUBLE-SUBMIT PREVENTION) TESTS ---

    @Test
    fun createTransactionConsecutiveCallsBlockedBySynchronousLock() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        // Call twice consecutively before coroutine completion
        viewModel.createTransaction(validRequest)
        viewModel.createTransaction(validRequest)
        delay(100)

        assertEquals(1, fakeApi.createCallCount)
        assertTrue(viewModel.mutationState.value is RemoteMutationUiState.Success)
    }

    @Test
    fun updateTransactionConsecutiveCallsBlockedBySynchronousLock() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(105L)
        delay(50)
        assertTrue(viewModel.detailState.value is RemoteDetailUiState.Success)

        viewModel.updateTransaction(105L, "MANUAL", validRequest)
        viewModel.updateTransaction(105L, "MANUAL", validRequest)
        delay(100)

        assertEquals(1, fakeApi.updateCallCount)
        assertTrue(viewModel.mutationState.value is RemoteMutationUiState.Success)
    }

    @Test
    fun deleteTransactionConsecutiveCallsBlockedBySynchronousLock() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.deleteTransaction(105L)
        viewModel.deleteTransaction(105L)
        delay(100)

        assertEquals(1, fakeApi.deleteCallCount)
        assertTrue(viewModel.mutationState.value is RemoteMutationUiState.Success)
    }

    // --- DELETE TESTS ---

    @Test
    fun deleteTransactionExecutesOnlyWhenCalledAndSucceeds() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        var successCallbackCalled = false
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.deleteTransaction(105L) {
            successCallbackCalled = true
        }
        delay(100)

        assertTrue(viewModel.mutationState.value is RemoteMutationUiState.Success)
        assertTrue(successCallbackCalled)
        assertEquals(1, fakeApi.deleteCallCount)
    }

    @Test
    fun deleteTransactionNotFoundProducesNotFoundState() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        fakeApi.deleteHandler = { _, _ -> Response.error(404, "Not Found".toResponseBody()) }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.deleteTransaction(999L)
        delay(100)

        assertEquals(RemoteMutationUiState.NotFound, viewModel.mutationState.value)
    }

    // --- SECURITY & SESSION TESTS ---

    @Test
    fun noWriteOperationsAllowedWhenNotLoggedIn() = runBlocking {
        currentSession = null
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.createTransaction(validRequest)
        assertEquals(RemoteMutationUiState.AuthenticationRequired, viewModel.mutationState.value)

        viewModel.updateTransaction(105L, "MANUAL", validRequest)
        assertEquals(RemoteMutationUiState.AuthenticationRequired, viewModel.mutationState.value)

        viewModel.deleteTransaction(105L)
        assertEquals(RemoteMutationUiState.AuthenticationRequired, viewModel.mutationState.value)

        assertEquals(0, fakeApi.createCallCount)
        assertEquals(0, fakeApi.updateCallCount)
        assertEquals(0, fakeApi.deleteCallCount)
    }

    @Test
    fun sessionSwitchDuringInFlightMutationRejectsResult() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val fakeApi = FakeTransactionCrudApi()
        fakeApi.createHandler = { _, _ ->
            release.await()
            Response.success(sampleTx)
        }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.createTransaction(validRequest)
        delay(20)
        assertEquals(RemoteMutationUiState.InProgress, viewModel.mutationState.value)

        // User logs out before server responds
        currentSession = null
        release.complete(Unit)
        delay(100)

        // Result from previous session must be discarded
        assertEquals(RemoteMutationUiState.AuthenticationRequired, viewModel.mutationState.value)
    }

    @Test
    fun loadDetailLateResponseFromOlderRequestIsDiscarded() = runBlocking {
        val slowDeferred = CompletableDeferred<Unit>()
        val fakeApi = FakeTransactionCrudApi()
        fakeApi.getDetailHandler = { _, id ->
            if (id == 101L) {
                slowDeferred.await()
                Response.success(sampleTx.copy(transactionId = 101L, title = "Slow Old 101"))
            } else {
                Response.success(sampleTx.copy(transactionId = 102L, title = "Fast New 102"))
            }
        }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(101L)
        viewModel.loadDetail(102L)
        delay(50)

        // Fast request 102 should be the active detail
        val state102 = viewModel.detailState.value
        assertTrue(state102 is RemoteDetailUiState.Success)
        assertEquals(102L, (state102 as RemoteDetailUiState.Success).transaction.transactionId)

        // Slow request 101 finishes late
        slowDeferred.complete(Unit)
        delay(50)

        // Detail must NOT be overwritten by the late response from 101
        val finalState = viewModel.detailState.value
        assertTrue(finalState is RemoteDetailUiState.Success)
        assertEquals(102L, (finalState as RemoteDetailUiState.Success).transaction.transactionId)
    }

    @Test
    fun checkSessionGuardsDetailStateOnLogoutAndSwitch() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(105L)
        delay(50)
        assertTrue(viewModel.detailState.value is RemoteDetailUiState.Success)

        // Logout
        currentSession = null
        viewModel.checkSession()
        assertEquals(RemoteDetailUiState.AuthenticationRequired, viewModel.detailState.value)

        // Login User B
        currentSession = AuthSessionSnapshot("token-b", "user-b", Long.MAX_VALUE)
        viewModel.loadDetail(105L)
        delay(50)
        assertTrue(viewModel.detailState.value is RemoteDetailUiState.Success)

        // Switch to User C
        currentSession = AuthSessionSnapshot("token-c", "user-c", Long.MAX_VALUE)
        viewModel.checkSession()
        assertEquals(RemoteDetailUiState.SessionChanged, viewModel.detailState.value)
    }

    @Test
    fun sessionSwitchImmediatelyAfterClickBeforeCoroutineStartsBlocksWrite() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        // User clicks Create transaction while sessionA is active
        viewModel.createTransaction(validRequest)

        // Immediately switch session before coroutine runs on Dispatchers.IO
        currentSession = AuthSessionSnapshot("token-user-b", "user-b", Long.MAX_VALUE)
        delay(100)

        // Write must NOT be sent to API, and state must reflect session invalidation
        assertEquals(0, fakeApi.createCallCount)
        assertEquals(RemoteMutationUiState.AuthenticationRequired, viewModel.mutationState.value)
    }

    @Test
    fun sessionSwitchImmediatelyAfterUpdateClickBeforeCoroutineStartsBlocksWrite() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(105L)
        delay(50)
        assertTrue(viewModel.detailState.value is RemoteDetailUiState.Success)

        // User clicks Update transaction while sessionA is active
        viewModel.updateTransaction(105L, "MANUAL", validRequest)

        // Immediately switch session before coroutine runs on Dispatchers.IO
        currentSession = AuthSessionSnapshot("token-user-b", "user-b", Long.MAX_VALUE)
        delay(100)

        // Write must NOT be sent to API
        assertEquals(0, fakeApi.updateCallCount)
        assertEquals(RemoteMutationUiState.AuthenticationRequired, viewModel.mutationState.value)
    }

    @Test
    fun sessionSwitchImmediatelyAfterDeleteClickBeforeCoroutineStartsBlocksWrite() = runBlocking {
        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        // User clicks Delete transaction while sessionA is active
        viewModel.deleteTransaction(105L)

        // Immediately switch session before coroutine runs on Dispatchers.IO
        currentSession = AuthSessionSnapshot("token-user-b", "user-b", Long.MAX_VALUE)
        delay(100)

        // Write must NOT be sent to API
        assertEquals(0, fakeApi.deleteCallCount)
        assertEquals(RemoteMutationUiState.AuthenticationRequired, viewModel.mutationState.value)
    }

    @Test
    fun zeroMutationOnTransactionStoreAndFinanceStore() = runBlocking {
        val (_, txStore, finStore) = setupTestLocalStores()
        val baselineTxList = txStore.transactions.toList()
        val baselineFinanceState = finStore.state
        assertEquals(1, baselineTxList.size)
        assertEquals(1, baselineFinanceState.wallets.size)

        val fakeApi = FakeTransactionCrudApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionCrudViewModel(repo, { currentSession })

        viewModel.loadDetail(105L)
        delay(50)
        viewModel.createTransaction(validRequest)
        delay(50)
        viewModel.updateTransaction(105L, "MANUAL", validRequest)
        delay(50)
        viewModel.deleteTransaction(105L)
        delay(50)

        // 1. Verify in-memory TransactionStore was completely untouched
        assertEquals(baselineTxList.size, txStore.transactions.size)
        assertEquals(baselineTxList[0].id, txStore.transactions[0].id)
        assertEquals(baselineTxList[0].title, txStore.transactions[0].title)
        assertEquals(0, txStore.insertCallCount)
        assertEquals(0, txStore.saveCallCount)
        assertEquals(0, txStore.deleteCallCount)

        // 2. Verify in-memory FinanceStore was completely untouched
        assertEquals(baselineFinanceState.wallets.size, finStore.state.wallets.size)
        assertEquals(baselineFinanceState.wallets[0].id, finStore.state.wallets[0].id)
        assertEquals(0, finStore.assignTransactionCallCount)
    }
}
