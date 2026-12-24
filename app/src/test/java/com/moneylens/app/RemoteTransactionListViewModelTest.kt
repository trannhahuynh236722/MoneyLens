package com.moneylens.app

import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.RemoteTransactionState
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionListViewModel
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionUiState
import kotlinx.coroutines.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDateTime

class RemoteTransactionListViewModelTest {

    private val sessionA = AuthSessionSnapshot("token-user-a", "user-101", Long.MAX_VALUE)
    private val sessionB = AuthSessionSnapshot("token-user-b", "user-202", Long.MAX_VALUE)
    private var currentSession: AuthSessionSnapshot? = sessionA

    private val sampleTx1 = TransactionDto(
        101L, 1L, "EXPENSE", "Cà phê sáng", BigDecimal("35000.00"),
        "The Coffee House", "2026-11-20T08:30:00", "Gặp bạn", "MANUAL"
    )
    private val sampleTx2 = TransactionDto(
        102L, 2L, "INCOME", "Thưởng dự án", BigDecimal("5000000.00"),
        null, "2026-11-20T17:00:00", "Công ty thưởng", "MANUAL"
    )

    open class FakeTransactionApi : TransactionApi {
        var getTransactionsCallCount = 0
        var createCallCount = 0
        var updateCallCount = 0
        var deleteCallCount = 0

        var getTransactionsHandler: suspend (String) -> Response<List<TransactionDto>> = {
            Response.success(emptyList())
        }

        override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> {
            getTransactionsCallCount++
            return getTransactionsHandler(authorization)
        }

        override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> {
            throw UnsupportedOperationException()
        }

        override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> {
            createCallCount++
            throw UnsupportedOperationException("Read-only list should never create")
        }

        override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto): Response<TransactionDto> {
            updateCallCount++
            throw UnsupportedOperationException("Read-only list should never update")
        }

        override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> {
            deleteCallCount++
            throw UnsupportedOperationException("Read-only list should never delete")
        }
    }

    @After
    fun tearDown() {
        AuthSessionStore.clear()
    }

    @Test
    fun initialStateIsIdle() {
        val fakeApi = FakeTransactionApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })
        assertEquals(RemoteTransactionUiState.Idle, viewModel.uiState.value)
        assertEquals(0, fakeApi.getTransactionsCallCount)
    }

    @Test
    fun notLoggedInProducesAuthenticationRequiredWithoutCallingApi() = runBlocking {
        currentSession = null
        val fakeApi = FakeTransactionApi()
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

        viewModel.checkSessionAndLoad()
        assertEquals(RemoteTransactionUiState.AuthenticationRequired, viewModel.uiState.value)
        assertEquals(0, fakeApi.getTransactionsCallCount)

        viewModel.refresh()
        assertEquals(RemoteTransactionUiState.AuthenticationRequired, viewModel.uiState.value)
        assertEquals(0, fakeApi.getTransactionsCallCount)
    }

    @Test
    fun successWithTransactionsUpdatesStateWithCorrectData() = runBlocking {
        val fakeApi = FakeTransactionApi()
        fakeApi.getTransactionsHandler = { Response.success(listOf(sampleTx1, sampleTx2)) }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

        viewModel.checkSessionAndLoad()
        // Wait for coroutine in viewModelScope to complete
        delay(100)

        val state = viewModel.uiState.value
        assertTrue(state is RemoteTransactionUiState.Success)
        val success = state as RemoteTransactionUiState.Success
        assertEquals(2, success.transactions.size)

        val first = success.transactions[0]
        assertEquals(101L, first.transactionId)
        assertEquals("Cà phê sáng", first.title)
        assertEquals(BigDecimal("35000.00"), first.amount)
        assertEquals("EXPENSE", first.transactionType)
        assertEquals("MANUAL", first.sourceType)

        val second = success.transactions[1]
        assertEquals(102L, second.transactionId)
        assertEquals("Thưởng dự án", second.title)
        assertEquals(BigDecimal("5000000.00"), second.amount)
        assertEquals("INCOME", second.transactionType)

        assertEquals(1, fakeApi.getTransactionsCallCount)
    }

    @Test
    fun emptyResponseProducesEmptyState() = runBlocking {
        val fakeApi = FakeTransactionApi()
        fakeApi.getTransactionsHandler = { Response.success(emptyList()) }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

        viewModel.checkSessionAndLoad()
        delay(100)

        assertEquals(RemoteTransactionUiState.Empty, viewModel.uiState.value)
        assertEquals(1, fakeApi.getTransactionsCallCount)
    }

    @Test
    fun manualRefreshTriggersReloadAndUpdatesState() = runBlocking {
        val fakeApi = FakeTransactionApi()
        var responseItems = emptyList<TransactionDto>()
        fakeApi.getTransactionsHandler = { Response.success(responseItems) }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

        viewModel.checkSessionAndLoad()
        delay(100)
        assertEquals(RemoteTransactionUiState.Empty, viewModel.uiState.value)
        assertEquals(1, fakeApi.getTransactionsCallCount)

        // New data arrived on backend
        responseItems = listOf(sampleTx1)
        viewModel.refresh()
        delay(100)

        assertTrue(viewModel.uiState.value is RemoteTransactionUiState.Success)
        val success = viewModel.uiState.value as RemoteTransactionUiState.Success
        assertEquals(1, success.transactions.size)
        assertEquals("Cà phê sáng", success.transactions[0].title)
        assertEquals(2, fakeApi.getTransactionsCallCount)
    }

    @Test
    fun networkErrorProducesNetworkErrorState() = runBlocking {
        val fakeApi = FakeTransactionApi()
        fakeApi.getTransactionsHandler = { throw IOException("Connection refused") }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

        viewModel.checkSessionAndLoad()
        delay(100)

        assertEquals(RemoteTransactionUiState.NetworkError, viewModel.uiState.value)
        assertEquals(1, fakeApi.getTransactionsCallCount)
    }

    @Test
    fun serverErrorProducesServerErrorStateWithStatusCode() = runBlocking {
        for (statusCode in listOf(500, 502, 503)) {
            val fakeApi = FakeTransactionApi()
            fakeApi.getTransactionsHandler = {
                Response.error(statusCode, "Server error".toResponseBody())
            }
            val repo = RemoteTransactionRepository(fakeApi, { currentSession })
            val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

            viewModel.checkSessionAndLoad()
            delay(100)

            assertEquals(RemoteTransactionUiState.ServerError(statusCode), viewModel.uiState.value)
        }
    }

    @Test
    fun forbiddenProducesForbiddenState() = runBlocking {
        val fakeApi = FakeTransactionApi()
        fakeApi.getTransactionsHandler = {
            Response.error(403, "Forbidden".toResponseBody())
        }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

        viewModel.checkSessionAndLoad()
        delay(100)

        assertEquals(RemoteTransactionUiState.Forbidden, viewModel.uiState.value)
    }

    @Test
    fun expiredSessionOr401ProducesAuthenticationRequired() = runBlocking {
        val fakeApi = FakeTransactionApi()
        fakeApi.getTransactionsHandler = {
            Response.error(401, "Unauthorized".toResponseBody())
        }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

        viewModel.checkSessionAndLoad()
        delay(100)

        assertEquals(RemoteTransactionUiState.AuthenticationRequired, viewModel.uiState.value)
    }

    @Test
    fun logoutClearsLoadedDataAndSetsAuthenticationRequired() = runBlocking {
        val fakeApi = FakeTransactionApi()
        fakeApi.getTransactionsHandler = { Response.success(listOf(sampleTx1)) }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

        viewModel.checkSessionAndLoad()
        delay(100)
        assertTrue(viewModel.uiState.value is RemoteTransactionUiState.Success)

        // User logs out
        currentSession = null
        viewModel.checkSessionAndLoad()

        // Immediate transition to AuthenticationRequired, previous data discarded
        assertEquals(RemoteTransactionUiState.AuthenticationRequired, viewModel.uiState.value)
    }

    @Test
    fun accountSwitchDiscardsPreviousUserData() = runBlocking {
        val fakeApi = FakeTransactionApi()
        fakeApi.getTransactionsHandler = { auth ->
            if (auth == "Bearer token-user-a") {
                Response.success(listOf(sampleTx1))
            } else {
                Response.success(listOf(sampleTx2))
            }
        }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

        // User A loads
        viewModel.checkSessionAndLoad()
        delay(100)
        val successA = viewModel.uiState.value as RemoteTransactionUiState.Success
        assertEquals(101L, successA.transactions[0].transactionId)

        // Switch to User B
        currentSession = sessionB
        viewModel.checkSessionAndLoad()
        delay(100)

        val successB = viewModel.uiState.value as RemoteTransactionUiState.Success
        assertEquals(102L, successB.transactions[0].transactionId)
        assertEquals("Thưởng dự án", successB.transactions[0].title)
    }

    @Test
    fun sessionChangeDuringInFlightCallDiscardsResponse() = runBlocking {
        val releaseCall = CompletableDeferred<Unit>()
        val fakeApi = FakeTransactionApi()
        fakeApi.getTransactionsHandler = {
            releaseCall.await()
            Response.success(listOf(sampleTx1))
        }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

        viewModel.checkSessionAndLoad()
        delay(20)
        assertEquals(RemoteTransactionUiState.Loading, viewModel.uiState.value)

        // While in-flight, user logs out
        currentSession = null
        releaseCall.complete(Unit)
        delay(100)

        // Response from old session must be rejected, not showing User A's data
        assertEquals(RemoteTransactionUiState.AuthenticationRequired, viewModel.uiState.value)
    }

    @Test
    fun mutationEventTriggersAutomaticRefresh() = runBlocking {
        val fakeApi = FakeTransactionApi()
        var fetchCount = 0
        fakeApi.getTransactionsHandler = {
            fetchCount++
            Response.success(listOf(sampleTx1))
        }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

        viewModel.checkSessionAndLoad()
        delay(50)
        assertEquals(1, fetchCount)

        // Trigger mutation event
        RemoteTransactionRepository.notifyMutation()
        delay(50)

        // Verify refresh was automatically invoked
        assertEquals(2, fetchCount)
    }

    @Test
    fun lateResponseFromOlderListRequestIsDiscarded() = runBlocking {
        val slowDeferred = CompletableDeferred<Unit>()
        var callIndex = 0
        val fakeApi = FakeTransactionApi()
        fakeApi.getTransactionsHandler = {
            callIndex++
            if (callIndex == 1) {
                slowDeferred.await()
                Response.success(listOf(sampleTx1))
            } else {
                Response.success(listOf(sampleTx2))
            }
        }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

        viewModel.refresh() // Call 1 (slow)
        viewModel.refresh() // Call 2 (fast)
        delay(50)

        val state2 = viewModel.uiState.value
        assertTrue(state2 is RemoteTransactionUiState.Success)
        assertEquals(102L, (state2 as RemoteTransactionUiState.Success).transactions[0].transactionId)

        // Call 1 returns late
        slowDeferred.complete(Unit)
        delay(50)

        // UI state remains with call 2's data
        val finalState = viewModel.uiState.value
        assertTrue(finalState is RemoteTransactionUiState.Success)
        assertEquals(102L, (finalState as RemoteTransactionUiState.Success).transactions[0].transactionId)
    }

    @Test
    fun noWriteRequestsOrLocalStoreMutationOccurs() = runBlocking {
        val (_, txStore, finStore) = setupTestLocalStores()
        val baselineTxList = txStore.transactions.toList()
        val baselineFinanceState = finStore.state
        assertEquals(1, baselineTxList.size)
        assertEquals(1, baselineFinanceState.wallets.size)

        val fakeApi = FakeTransactionApi()
        fakeApi.getTransactionsHandler = { Response.success(listOf(sampleTx1)) }
        val repo = RemoteTransactionRepository(fakeApi, { currentSession })
        val viewModel = RemoteTransactionListViewModel(repo, { currentSession })

        viewModel.checkSessionAndLoad()
        delay(50)
        viewModel.refresh()
        delay(50)

        // Verify zero write requests made
        assertEquals(0, fakeApi.createCallCount)
        assertEquals(0, fakeApi.updateCallCount)
        assertEquals(0, fakeApi.deleteCallCount)
        assertEquals(2, fakeApi.getTransactionsCallCount)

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
