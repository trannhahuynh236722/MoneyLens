package com.moneylens.app

import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.FinanceWallet
import com.moneylens.app.data.RemoteBalanceCalculationStatus
import com.moneylens.app.data.RemoteBalanceUnavailableReason
import com.moneylens.app.data.RemoteFinanceWalletRepository
import com.moneylens.app.data.RemoteWalletKind
import com.moneylens.app.data.WalletKind
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.finance.ArchiveWalletDto
import com.moneylens.app.data.remote.finance.CreateWalletDto
import com.moneylens.app.data.remote.finance.FinanceWalletApi
import com.moneylens.app.data.remote.finance.FinanceWalletBalanceDto
import com.moneylens.app.data.remote.finance.FinanceWalletBalancesSummaryDto
import com.moneylens.app.data.remote.finance.FinanceWalletDto
import com.moneylens.app.data.remote.finance.UpdateWalletDto
import com.moneylens.app.data.safeTotalWalletBalance
import com.moneylens.app.data.safeWalletBalance
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceWalletsUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceWalletsViewModel
import com.moneylens.app.ui.screens.finance.remote.RemoteWalletDetailUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteWalletMutationAction
import com.moneylens.app.ui.screens.finance.remote.RemoteWalletMutationPhase
import com.moneylens.app.ui.screens.finance.remote.aggregateUnavailableMessage
import com.moneylens.app.ui.screens.finance.remote.remoteWalletAssetName
import com.moneylens.app.ui.screens.finance.remote.unavailableReasonMessage
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import java.io.IOException
import java.math.BigDecimal

class RemoteFinanceWalletsViewModelTest {

    private val session101 = AuthSessionSnapshot("jwt-101", "101", Long.MAX_VALUE)
    private val session202 = AuthSessionSnapshot("jwt-202", "202", Long.MAX_VALUE)
    private var currentSession: AuthSessionSnapshot? = session101
    private var currentEmail: String? = "qa101@example.com"

    private fun walletDto(
        id: Long,
        name: String,
        kind: String,
        opening: Long,
        iconKey: String? = "wallet",
        defaultWallet: Boolean = false,
        archived: Boolean = false
    ) = FinanceWalletDto(
        walletId = id,
        clientUuid = "11111111-1111-4111-8111-11111111111$id",
        name = name,
        kind = kind,
        openingBalance = BigDecimal.valueOf(opening),
        iconKey = iconKey,
        defaultWallet = defaultWallet,
        active = !archived,
        archived = archived
    )

    private fun balanceDto(
        id: Long,
        name: String,
        kind: String,
        opening: Long,
        current: Long?,
        income: Long? = 0L,
        expense: Long? = 0L,
        defaultWallet: Boolean = false,
        archived: Boolean = false,
        status: String = "AVAILABLE"
    ) = FinanceWalletBalanceDto(
        walletId = id,
        name = name,
        kind = kind,
        openingBalance = BigDecimal.valueOf(opening),
        totalAssignedIncome = income?.let(BigDecimal::valueOf),
        totalAssignedExpense = expense?.let(BigDecimal::valueOf),
        totalIncomingTransfers = if (status == "AVAILABLE") BigDecimal.ZERO else null,
        totalOutgoingTransfers = if (status == "AVAILABLE") BigDecimal.ZERO else null,
        currentBalance = current?.let(BigDecimal::valueOf),
        assignedTransactionCount = 1L,
        defaultWallet = defaultWallet,
        active = !archived,
        archived = archived,
        calculationStatus = status
    )

    private class FakeWalletApi : FinanceWalletApi {
        var walletsCalls = 0
        var balancesCalls = 0
        var singleWalletCalls = 0
        var singleBalanceCalls = 0
        var createCalls = 0
        var updateCalls = 0
        var archiveCalls = 0
        var defaultCalls = 0

        val createdRequests = mutableListOf<CreateWalletDto>()
        val updatedRequests = mutableListOf<Pair<Long, UpdateWalletDto>>()
        val archiveRequests = mutableListOf<Pair<Long, ArchiveWalletDto>>()
        val defaultRequests = mutableListOf<Long>()

        var walletsHandler: suspend (String) -> Response<List<FinanceWalletDto>> = {
            Response.success(emptyList())
        }
        var balancesHandler: suspend (String) -> Response<FinanceWalletBalancesSummaryDto> = {
            Response.success(
                FinanceWalletBalancesSummaryDto(
                    includeArchived = true,
                    walletCount = 0,
                    unavailableWalletCount = 0,
                    totalOpeningBalance = BigDecimal.ZERO,
                    totalAssignedIncome = BigDecimal.ZERO,
                    totalAssignedExpense = BigDecimal.ZERO,
                    totalCurrentBalance = BigDecimal.ZERO,
                    calculationStatus = "AVAILABLE",
                    wallets = emptyList()
                )
            )
        }
        var singleWalletHandler: suspend (String, Long) -> Response<FinanceWalletDto> = { _, _ ->
            Response.error(404, "not found".toResponseBody())
        }
        var singleBalanceHandler: suspend (String, Long) -> Response<FinanceWalletBalanceDto> = { _, _ ->
            Response.error(404, "not found".toResponseBody())
        }
        var createHandler: suspend (String, CreateWalletDto) -> Response<FinanceWalletDto> = { _, _ ->
            Response.error(500, "unconfigured".toResponseBody())
        }
        var updateHandler: suspend (String, Long, UpdateWalletDto) -> Response<FinanceWalletDto> = { _, _, _ ->
            Response.error(500, "unconfigured".toResponseBody())
        }
        var archiveHandler: suspend (String, Long, ArchiveWalletDto) -> Response<FinanceWalletDto> = { _, _, _ ->
            Response.error(500, "unconfigured".toResponseBody())
        }
        var defaultHandler: suspend (String, Long) -> Response<FinanceWalletDto> = { _, _ ->
            Response.error(500, "unconfigured".toResponseBody())
        }

        override suspend fun getWallets(authorization: String, includeArchived: Boolean?): Response<List<FinanceWalletDto>> {
            walletsCalls++
            return walletsHandler(authorization)
        }

        override suspend fun getWallet(authorization: String, walletId: Long): Response<FinanceWalletDto> {
            singleWalletCalls++
            return singleWalletHandler(authorization, walletId)
        }

        override suspend fun getWalletBalances(authorization: String, includeArchived: Boolean?): Response<FinanceWalletBalancesSummaryDto> {
            balancesCalls++
            return balancesHandler(authorization)
        }

        override suspend fun getWalletBalance(authorization: String, walletId: Long): Response<FinanceWalletBalanceDto> {
            singleBalanceCalls++
            return singleBalanceHandler(authorization, walletId)
        }

        override suspend fun createWallet(authorization: String, request: CreateWalletDto): Response<FinanceWalletDto> {
            createCalls++
            createdRequests.add(request)
            return createHandler(authorization, request)
        }

        override suspend fun updateWallet(authorization: String, walletId: Long, request: UpdateWalletDto): Response<FinanceWalletDto> {
            updateCalls++
            updatedRequests.add(walletId to request)
            return updateHandler(authorization, walletId, request)
        }

        override suspend fun archiveWallet(authorization: String, walletId: Long, request: ArchiveWalletDto): Response<FinanceWalletDto> {
            archiveCalls++
            archiveRequests.add(walletId to request)
            return archiveHandler(authorization, walletId, request)
        }

        override suspend fun setDefaultWallet(authorization: String, walletId: Long): Response<FinanceWalletDto> {
            defaultCalls++
            defaultRequests.add(walletId)
            return defaultHandler(authorization, walletId)
        }
    }

    private suspend fun awaitState(
        vm: RemoteFinanceWalletsViewModel,
        predicate: (RemoteFinanceWalletsUiState) -> Boolean
    ): RemoteFinanceWalletsUiState = withTimeout(3_000L) {
        while (!predicate(vm.uiState.value)) {
            delay(10)
        }
        vm.uiState.value
    }

    @After
    fun tearDown() {
        AuthSessionStore.clear()
    }

    @Test
    fun initialStateIsIdleAndNoNetworkCallWhenUnauthenticated() = runBlocking {
        currentSession = null
        val api = FakeWalletApi()
        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val vm = RemoteFinanceWalletsViewModel(repo, { currentSession }, { currentEmail })

        assertEquals(RemoteFinanceWalletsUiState.Idle, vm.uiState.value)
        vm.checkSessionAndLoad()
        assertEquals(RemoteFinanceWalletsUiState.AuthenticationRequired, vm.uiState.value)
        assertEquals(0, api.walletsCalls)
        assertEquals(0, api.balancesCalls)
    }

    @Test
    fun loadsActiveArchivedDefaultNegativeAndLargeVndWallets() = runBlocking {
        val api = FakeWalletApi()
        api.walletsHandler = {
            Response.success(
                listOf(
                    walletDto(1L, "Tiền mặt", "CASH", 500_000_000_000_000L, defaultWallet = true),
                    walletDto(2L, "Ngân hàng âm", "BANK", 100_000L),
                    walletDto(3L, "Ví cũ", "EWALLET", 200_000L, archived = true)
                )
            )
        }
        api.balancesHandler = {
            Response.success(
                FinanceWalletBalancesSummaryDto(
                    includeArchived = true,
                    walletCount = 3,
                    unavailableWalletCount = 0,
                    totalOpeningBalance = BigDecimal.valueOf(500_000_000_300_000L),
                    totalAssignedIncome = BigDecimal.ZERO,
                    totalAssignedExpense = BigDecimal.valueOf(400_000L),
                    totalCurrentBalance = BigDecimal.valueOf(499_999_999_900_000L),
                    calculationStatus = "AVAILABLE",
                    wallets = listOf(
                        balanceDto(1L, "Tiền mặt", "CASH", 500_000_000_000_000L, 500_000_000_000_000L, defaultWallet = true),
                        balanceDto(2L, "Ngân hàng âm", "BANK", 100_000L, -300_000L, expense = 400_000L),
                        balanceDto(3L, "Ví cũ", "EWALLET", 200_000L, 200_000L, archived = true)
                    )
                )
            )
        }

        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val vm = RemoteFinanceWalletsViewModel(repo, { currentSession }, { currentEmail })

        vm.checkSessionAndLoad()
        val state = awaitState(vm) { it is RemoteFinanceWalletsUiState.Success } as RemoteFinanceWalletsUiState.Success

        assertEquals(3, state.items.size)
        assertEquals(RemoteWalletKind.CASH, state.items[0].metadata.kind)
        assertTrue(state.items[0].metadata.defaultWallet)
        assertEquals(-300_000L, state.items[1].balance?.currentBalance)
        assertTrue(state.items[2].metadata.archived)
        assertEquals(499_999_999_900_000L, state.summary.totalCurrentBalance)
        assertEquals("qa101@example.com", state.userEmail)
    }

    @Test
    fun emptyListProducesEmptyStateWithoutModifyingLocalFinanceOrTransactions() = runBlocking {
        val (_, localTx, localFinance) = setupTestLocalStores()
        val walletsBefore = localFinance.state.wallets.toList()
        val assignmentsBefore = localFinance.state.assignments.toMap()
        val api = FakeWalletApi()
        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val vm = RemoteFinanceWalletsViewModel(repo, { currentSession }, { currentEmail })

        vm.checkSessionAndLoad()
        val state = awaitState(vm) { it is RemoteFinanceWalletsUiState.Empty }
        assertTrue(state is RemoteFinanceWalletsUiState.Empty)
        assertEquals(walletsBefore, localFinance.state.wallets)
        assertEquals(assignmentsBefore, localFinance.state.assignments)
        assertEquals(0, localFinance.assignTransactionCallCount)
        assertEquals(0, localTx.insertCallCount)
        assertEquals(0, localTx.saveCallCount)
        assertEquals(0, localTx.deleteCallCount)
    }

    @Test
    fun unavailableFractionalAndOverflowStatesDoNotShowZeroTotalAndExposeVietnameseExplanation() = runBlocking {
        val api = FakeWalletApi()
        api.walletsHandler = {
            Response.success(listOf(walletDto(1L, "Ví lẻ", "CASH", 50_000L)))
        }
        api.balancesHandler = {
            Response.success(
                FinanceWalletBalancesSummaryDto(
                    includeArchived = true,
                    walletCount = 1,
                    unavailableWalletCount = 1,
                    totalOpeningBalance = BigDecimal.valueOf(50_000L),
                    totalAssignedIncome = null,
                    totalAssignedExpense = null,
                    totalCurrentBalance = null,
                    calculationStatus = "UNAVAILABLE_FRACTIONAL_AMOUNT",
                    wallets = listOf(
                        balanceDto(
                            id = 1L,
                            name = "Ví lẻ",
                            kind = "CASH",
                            opening = 50_000L,
                            current = null,
                            income = null,
                            expense = null,
                            status = "UNAVAILABLE_FRACTIONAL_AMOUNT"
                        )
                    )
                )
            )
        }

        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val vm = RemoteFinanceWalletsViewModel(repo, { currentSession }, { currentEmail })
        vm.checkSessionAndLoad()

        val state = awaitState(vm) { it is RemoteFinanceWalletsUiState.Success } as RemoteFinanceWalletsUiState.Success
        assertNull(state.summary.totalCurrentBalance)
        assertNull(state.items[0].balance?.currentBalance)
        val msg = aggregateUnavailableMessage(state.summary.calculationStatus, state.summary.unavailableWalletCount)
        assertTrue(msg.contains("thập phân"))
        assertTrue(
            aggregateUnavailableMessage(RemoteBalanceCalculationStatus.UNAVAILABLE_OVERFLOW, 1)
                .contains("giới hạn")
        )
    }

    @Test
    fun balancesEndpointFailureSeparatesMetadataFromUnavailableBalancesAndRetryRecovers() = runBlocking {
        var attempt = 0
        val api = FakeWalletApi()
        api.walletsHandler = { Response.success(listOf(walletDto(1L, "Tiền mặt", "CASH", 100_000L))) }
        api.balancesHandler = {
            attempt++
            if (attempt == 1) {
                Response.error(500, "down".toResponseBody())
            } else {
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = true,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(100_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(100_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(1L, "Tiền mặt", "CASH", 100_000L, 100_000L))
                    )
                )
            }
        }

        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val vm = RemoteFinanceWalletsViewModel(repo, { currentSession }, { currentEmail })

        vm.checkSessionAndLoad()
        val unavailable = awaitState(vm) { it is RemoteFinanceWalletsUiState.BalancesUnavailable } as RemoteFinanceWalletsUiState.BalancesUnavailable
        assertEquals(1, unavailable.wallets.size)
        assertEquals(RemoteBalanceUnavailableReason.ServerError(500), unavailable.reason)
        assertTrue(unavailableReasonMessage(unavailable.reason).contains("500"))

        vm.retry()
        val recovered = awaitState(vm) { it is RemoteFinanceWalletsUiState.Success } as RemoteFinanceWalletsUiState.Success
        assertEquals(100_000L, recovered.summary.totalCurrentBalance)
    }

    @Test
    fun explicitRetryRecoversAfterNetworkAndServerErrors() = runBlocking {
        var attempt = 0
        val api = FakeWalletApi()
        api.walletsHandler = {
            attempt++
            when (attempt) {
                1 -> throw IOException("timeout")
                2 -> Response.error(500, "err".toResponseBody())
                else -> Response.success(listOf(walletDto(1L, "Tiền mặt", "CASH", 250_000L)))
            }
        }
        api.balancesHandler = {
            Response.success(
                FinanceWalletBalancesSummaryDto(
                    includeArchived = true,
                    walletCount = 1,
                    unavailableWalletCount = 0,
                    totalOpeningBalance = BigDecimal.valueOf(250_000L),
                    totalAssignedIncome = BigDecimal.ZERO,
                    totalAssignedExpense = BigDecimal.ZERO,
                    totalCurrentBalance = BigDecimal.valueOf(250_000L),
                    calculationStatus = "AVAILABLE",
                    wallets = listOf(balanceDto(1L, "Tiền mặt", "CASH", 250_000L, 250_000L))
                )
            )
        }

        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val vm = RemoteFinanceWalletsViewModel(repo, { currentSession }, { currentEmail })

        vm.checkSessionAndLoad()
        assertEquals(RemoteFinanceWalletsUiState.NetworkError, awaitState(vm) { it == RemoteFinanceWalletsUiState.NetworkError })

        vm.retry()
        assertEquals(RemoteFinanceWalletsUiState.ServerError(500), awaitState(vm) { it == RemoteFinanceWalletsUiState.ServerError(500) })

        vm.retry()
        val ok = awaitState(vm) { it is RemoteFinanceWalletsUiState.Success } as RemoteFinanceWalletsUiState.Success
        assertEquals(250_000L, ok.summary.totalCurrentBalance)
    }

    @Test
    fun forbiddenConflictAndUnauthorizedProduceExplicitUiStates() = runBlocking {
        val api = FakeWalletApi()
        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val vm = RemoteFinanceWalletsViewModel(repo, { currentSession }, { currentEmail })

        api.walletsHandler = { Response.error(403, "forbidden".toResponseBody()) }
        vm.refresh()
        assertEquals(RemoteFinanceWalletsUiState.Forbidden, awaitState(vm) { it == RemoteFinanceWalletsUiState.Forbidden })

        api.walletsHandler = { Response.error(409, "conflict".toResponseBody()) }
        vm.refresh()
        assertEquals(RemoteFinanceWalletsUiState.Conflict, awaitState(vm) { it == RemoteFinanceWalletsUiState.Conflict })

        api.walletsHandler = { Response.error(401, "unauthorized".toResponseBody()) }
        vm.refresh()
        assertEquals(RemoteFinanceWalletsUiState.AuthenticationRequired, awaitState(vm) { it == RemoteFinanceWalletsUiState.AuthenticationRequired })
    }

    @Test
    fun logoutAndAccountSwitchDuringInFlightNeverLeakStaleWalletsOrBalances() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val api = FakeWalletApi()
        api.walletsHandler = { auth ->
            if (auth == "Bearer jwt-101") {
                gate.await()
                Response.success(listOf(walletDto(101L, "Ví A", "CASH", 1_000_000L)))
            } else {
                Response.success(listOf(walletDto(202L, "Ví B", "BANK", 50_000L)))
            }
        }
        api.balancesHandler = { auth ->
            if (auth == "Bearer jwt-101") {
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = true,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(1_000_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(101L, "Ví A", "CASH", 1_000_000L, 1_000_000L))
                    )
                )
            } else {
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = true,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(50_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(50_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(202L, "Ví B", "BANK", 50_000L, 50_000L))
                    )
                )
            }
        }

        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val vm = RemoteFinanceWalletsViewModel(repo, { currentSession }, { currentEmail })

        vm.checkSessionAndLoad()
        awaitState(vm) { it == RemoteFinanceWalletsUiState.Loading }

        // Logout during in-flight
        currentSession = null
        currentEmail = null
        vm.clearForLogout()
        gate.complete(Unit)
        assertEquals(RemoteFinanceWalletsUiState.AuthenticationRequired, vm.uiState.value)

        // Account switch to User B
        currentSession = session202
        currentEmail = "qa202@example.com"
        vm.checkSessionAndLoad()
        val stateB = awaitState(vm) { it is RemoteFinanceWalletsUiState.Success } as RemoteFinanceWalletsUiState.Success
        assertEquals(1, stateB.items.size)
        assertEquals(202L, stateB.items[0].metadata.walletId)
        assertEquals(50_000L, stateB.summary.totalCurrentBalance)
    }

    @Test
    fun staleSlowResponseIsIgnoredInFavorOfNewerRequest() = runBlocking {
        val call1Entered = CompletableDeferred<Unit>()
        val slowGate = CompletableDeferred<Unit>()
        var callIndex = 0
        val api = FakeWalletApi()
        api.walletsHandler = {
            callIndex++
            if (callIndex == 1) {
                call1Entered.complete(Unit)
                slowGate.await()
                Response.success(listOf(walletDto(1L, "Ví cũ", "CASH", 100L)))
            } else {
                Response.success(listOf(walletDto(2L, "Ví mới", "BANK", 900_000L)))
            }
        }
        api.balancesHandler = {
            Response.success(
                FinanceWalletBalancesSummaryDto(
                    includeArchived = true,
                    walletCount = 1,
                    unavailableWalletCount = 0,
                    totalOpeningBalance = BigDecimal.valueOf(900_000L),
                    totalAssignedIncome = BigDecimal.ZERO,
                    totalAssignedExpense = BigDecimal.ZERO,
                    totalCurrentBalance = BigDecimal.valueOf(900_000L),
                    calculationStatus = "AVAILABLE",
                    wallets = listOf(balanceDto(2L, "Ví mới", "BANK", 900_000L, 900_000L))
                )
            )
        }

        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val vm = RemoteFinanceWalletsViewModel(repo, { currentSession }, { currentEmail })

        vm.refresh()
        call1Entered.await()
        vm.refresh()
        val latest = awaitState(vm) { it is RemoteFinanceWalletsUiState.Success } as RemoteFinanceWalletsUiState.Success
        assertEquals(2L, latest.items.single().metadata.walletId)

        slowGate.complete(Unit)
        delay(50)
        val afterSlow = vm.uiState.value as RemoteFinanceWalletsUiState.Success
        assertEquals(2L, afterSlow.items.single().metadata.walletId)
    }

    @Test
    fun iconFallbacksAndLocalFinanceStoreIsolationRemainIntact() = runBlocking {
        assertEquals("ff415.svg", remoteWalletAssetName("unsupported_crypto_icon"))
        assertEquals("ff415.svg", remoteWalletAssetName(null))
        assertEquals("dbce8.svg", remoteWalletAssetName("wallet"))

        // Local FinanceState wallet & assignment model calculations stay independent of remote loads
        val localWallet = FinanceWallet("local-uuid-1", "Ví cá nhân", WalletKind.CASH, 500_000L, "wallet", false)
        val localTx = TransactionUi(
            id = 1L,
            title = "Ăn trưa",
            category = "Ăn uống",
            amount = 50_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "29/11/2026",
            time = "12:00",
            merchant = null,
            iconKey = "food",
            hasImage = false
        )
        val localState = FinanceState(
            wallets = listOf(localWallet),
            assignments = mapOf(1L to "local-uuid-1"),
            defaultWalletId = "local-uuid-1"
        )
        assertEquals(450_000L, localState.safeWalletBalance("local-uuid-1", listOf(localTx)))
        assertEquals(450_000L, localState.safeTotalWalletBalance(listOf(localTx)))
    }

    @Test
    fun createEditArchiveRestoreSetDefaultAndDetailLifecyclePreservesLocalStores() = runBlocking {
        val (_, localTx, localFinance) = setupTestLocalStores()
        val localWalletsBefore = localFinance.state.wallets.toList()
        val localAssignmentsBefore = localFinance.state.assignments.toMap()

        val serverWallets = mutableListOf(
            walletDto(1L, "Tiền mặt", "CASH", 500_000L, defaultWallet = true)
        )
        val api = FakeWalletApi()
        api.walletsHandler = { Response.success(serverWallets.toList()) }
        api.balancesHandler = {
            val balances = serverWallets.map { w ->
                balanceDto(
                    id = w.walletId!!,
                    name = w.name!!,
                    kind = w.kind!!,
                    opening = w.openingBalance!!.toLong(),
                    current = w.openingBalance.toLong() + if (w.walletId == 1L) 200_000L else 0L,
                    income = if (w.walletId == 1L) 200_000L else 0L,
                    expense = 0L,
                    defaultWallet = w.defaultWallet!!,
                    archived = w.archived!!
                )
            }
            Response.success(
                FinanceWalletBalancesSummaryDto(
                    includeArchived = true,
                    walletCount = balances.size,
                    unavailableWalletCount = 0,
                    totalOpeningBalance = BigDecimal.valueOf(balances.sumOf { it.openingBalance!!.toLong() }),
                    totalAssignedIncome = BigDecimal.valueOf(200_000L),
                    totalAssignedExpense = BigDecimal.ZERO,
                    totalCurrentBalance = BigDecimal.valueOf(balances.sumOf { it.currentBalance!!.toLong() }),
                    calculationStatus = "AVAILABLE",
                    wallets = balances
                )
            )
        }
        api.singleWalletHandler = { _, id ->
            val found = serverWallets.find { it.walletId == id }
            if (found != null) Response.success(found) else Response.error(404, "not found".toResponseBody())
        }
        api.singleBalanceHandler = { _, id ->
            val found = serverWallets.find { it.walletId == id }
            if (found != null) {
                Response.success(
                    balanceDto(
                        id = found.walletId!!,
                        name = found.name!!,
                        kind = found.kind!!,
                        opening = found.openingBalance!!.toLong(),
                        current = found.openingBalance!!.toLong(),
                        defaultWallet = found.defaultWallet!!,
                        archived = found.archived!!
                    )
                )
            } else {
                Response.error(404, "not found".toResponseBody())
            }
        }
        api.createHandler = { _, req ->
            if (req.defaultWallet == true) {
                serverWallets.replaceAll { it.copy(defaultWallet = false) }
            }
            val created = walletDto(
                id = 2L,
                name = req.name,
                kind = req.kind,
                opening = req.openingBalance.toLong(),
                iconKey = req.iconKey,
                defaultWallet = req.defaultWallet == true
            )
            serverWallets.add(created)
            Response.success(201, created)
        }
        api.updateHandler = { _, id, req ->
            val idx = serverWallets.indexOfFirst { it.walletId == id }
            val existing = serverWallets[idx]
            if (req.defaultWallet == true) {
                serverWallets.replaceAll { it.copy(defaultWallet = false) }
            }
            val updated = existing.copy(
                name = req.name,
                kind = req.kind,
                openingBalance = req.openingBalance,
                iconKey = req.iconKey ?: "wallet",
                defaultWallet = req.defaultWallet ?: existing.defaultWallet
            )
            serverWallets[idx] = updated
            Response.success(updated)
        }
        api.archiveHandler = { _, id, req ->
            val idx = serverWallets.indexOfFirst { it.walletId == id }
            val existing = serverWallets[idx]
            val updated = existing.copy(
                active = !req.archived,
                archived = req.archived,
                defaultWallet = if (req.archived) false else existing.defaultWallet
            )
            serverWallets[idx] = updated
            Response.success(updated)
        }
        api.defaultHandler = { _, id ->
            serverWallets.replaceAll { w -> w.copy(defaultWallet = (w.walletId == id)) }
            Response.success(serverWallets.first { it.walletId == id })
        }

        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val vm = RemoteFinanceWalletsViewModel(
            repository = repo,
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail },
            uuidGenerator = { "11111111-2222-4333-8444-555555555555" }
        )

        vm.checkSessionAndLoad()
        awaitState(vm) { it is RemoteFinanceWalletsUiState.Success }

        // 1. Create wallet
        vm.openCreateEditor()
        vm.updateDraftName("  Ngân hàng Tech  ")
        vm.updateDraftKind(RemoteWalletKind.BANK)
        vm.updateDraftOpeningBalance("1500000")
        vm.updateDraftIcon("home")
        vm.updateDraftDefault(false)
        vm.submitEditor()

        withTimeout(3_000L) {
            while (vm.mutationPhase.value !is RemoteWalletMutationPhase.Success) delay(10)
        }
        assertNull(vm.editorDraft.value)
        val afterCreate = awaitState(vm) {
            it is RemoteFinanceWalletsUiState.Success && it.items.size == 2
        } as RemoteFinanceWalletsUiState.Success
        assertEquals("Ngân hàng Tech", afterCreate.items[1].metadata.name)
        assertEquals(2_200_000L, afterCreate.summary.totalCurrentBalance)

        // 2. Open wallet detail
        vm.openWalletDetail(2L)
        withTimeout(3_000L) {
            while (vm.detailState.value !is RemoteWalletDetailUiState.Loaded) delay(10)
        }
        val loadedDetail = vm.detailState.value as RemoteWalletDetailUiState.Loaded
        assertEquals(1_500_000L, loadedDetail.item.balance?.currentBalance)

        // 3. Edit wallet
        vm.openEditEditor(loadedDetail.item)
        assertEquals(1_500_000L, vm.editorDraft.value?.serverCurrentBalance)
        vm.updateDraftName("Ngân hàng chính")
        vm.updateDraftOpeningBalance("2000000")
        vm.submitEditor()
        withTimeout(3_000L) {
            while ((vm.mutationPhase.value as? RemoteWalletMutationPhase.Success)?.action != RemoteWalletMutationAction.UPDATE) {
                delay(10)
            }
        }
        val afterEdit = awaitState(vm) {
            it is RemoteFinanceWalletsUiState.Success && it.items.any { w -> w.metadata.name == "Ngân hàng chính" }
        } as RemoteFinanceWalletsUiState.Success
        assertEquals(2_000_000L, afterEdit.items.first { it.metadata.walletId == 2L }.metadata.openingBalance)

        // 4. Set default wallet
        vm.setDefaultWallet(afterEdit.items.first { it.metadata.walletId == 2L }.metadata)
        withTimeout(3_000L) {
            while ((vm.mutationPhase.value as? RemoteWalletMutationPhase.Success)?.action != RemoteWalletMutationAction.SET_DEFAULT) {
                delay(10)
            }
        }
        val afterDefault = awaitState(vm) {
            it is RemoteFinanceWalletsUiState.Success && it.items.first { w -> w.metadata.walletId == 2L }.metadata.defaultWallet
        } as RemoteFinanceWalletsUiState.Success
        assertTrue(afterDefault.items.first { it.metadata.walletId == 2L }.metadata.defaultWallet)

        // 5. Archive wallet
        vm.requestArchiveToggle(afterDefault.items.first { it.metadata.walletId == 2L }.metadata)
        vm.confirmArchiveToggle()
        withTimeout(3_000L) {
            while ((vm.mutationPhase.value as? RemoteWalletMutationPhase.Success)?.action != RemoteWalletMutationAction.ARCHIVE) {
                delay(10)
            }
        }
        val afterArchive = awaitState(vm) {
            it is RemoteFinanceWalletsUiState.Success && it.items.first { w -> w.metadata.walletId == 2L }.metadata.archived
        } as RemoteFinanceWalletsUiState.Success
        assertFalse(afterArchive.items.first { it.metadata.walletId == 2L }.metadata.defaultWallet)

        // 6. Restore wallet
        vm.requestArchiveToggle(afterArchive.items.first { it.metadata.walletId == 2L }.metadata)
        vm.confirmArchiveToggle()
        withTimeout(3_000L) {
            while ((vm.mutationPhase.value as? RemoteWalletMutationPhase.Success)?.action != RemoteWalletMutationAction.RESTORE) {
                delay(10)
            }
        }
        val afterRestore = awaitState(vm) {
            it is RemoteFinanceWalletsUiState.Success && !it.items.first { w -> w.metadata.walletId == 2L }.metadata.archived
        } as RemoteFinanceWalletsUiState.Success
        assertTrue(afterRestore.items.first { it.metadata.walletId == 2L }.metadata.active)

        // Verify local stores untouched
        assertEquals(localWalletsBefore, localFinance.state.wallets)
        assertEquals(localAssignmentsBefore, localFinance.state.assignments)
        assertEquals(0, localFinance.assignTransactionCallCount)
        assertEquals(0, localTx.insertCallCount)
        assertEquals(0, localTx.saveCallCount)
        assertEquals(0, localTx.deleteCallCount)
    }

    @Test
    fun doubleSubmitBlockedAndNetworkFailurePreservesClientUuidUntilPayloadChanges() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var uuidSeq = 0
        val api = FakeWalletApi()
        api.walletsHandler = { Response.success(emptyList()) }
        api.createHandler = { _, req ->
            if (api.createCalls == 1) {
                gate.await()
                throw IOException("timeout after send")
            } else {
                Response.success(
                    200,
                    walletDto(9L, req.name, req.kind, req.openingBalance.toLong(), req.iconKey, req.defaultWallet == true)
                )
            }
        }

        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val vm = RemoteFinanceWalletsViewModel(
            repository = repo,
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail },
            uuidGenerator = { "00000000-0000-4000-8000-00000000000${++uuidSeq}" }
        )

        vm.checkSessionAndLoad()
        awaitState(vm) { it is RemoteFinanceWalletsUiState.Empty }

        vm.openCreateEditor()
        vm.updateDraftName("Ví Momo")
        vm.updateDraftKind(RemoteWalletKind.EWALLET)
        vm.updateDraftOpeningBalance("300000")

        // Double tap submit while in-flight -> second tap ignored
        vm.submitEditor()
        vm.submitEditor()
        withTimeout(2_000L) {
            while (api.createCalls == 0) delay(10)
        }
        assertEquals(1, api.createCalls)

        gate.complete(Unit)
        withTimeout(3_000L) {
            while (vm.mutationPhase.value !is RemoteWalletMutationPhase.NetworkError) delay(10)
        }
        assertNotNull(vm.editorDraft.value) // Draft remains open for user inspection/retry

        // Manual retry with identical payload keeps same clientUuid
        vm.submitEditor()
        withTimeout(3_000L) {
            while (vm.mutationPhase.value !is RemoteWalletMutationPhase.Success) delay(10)
        }
        assertEquals(2, api.createdRequests.size)
        assertEquals(api.createdRequests[0].clientUuid, api.createdRequests[1].clientUuid)

        // New create after network failure + payload change rotates clientUuid
        api.createCalls = 0
        val gate2 = CompletableDeferred<Unit>()
        api.createHandler = { _, req ->
            if (api.createCalls == 1) {
                gate2.await()
                throw IOException("drop")
            } else {
                Response.success(201, walletDto(10L, req.name, req.kind, req.openingBalance.toLong()))
            }
        }
        vm.openCreateEditor()
        vm.updateDraftName("Ví A")
        vm.updateDraftOpeningBalance("100")
        vm.submitEditor()
        withTimeout(2_000L) {
            while (api.createCalls == 0) delay(10)
        }
        gate2.complete(Unit)
        withTimeout(3_000L) {
            while (vm.mutationPhase.value !is RemoteWalletMutationPhase.NetworkError) delay(10)
        }
        val firstUuid = api.createdRequests.last().clientUuid
        vm.updateDraftName("Ví B")
        assertNotEquals(firstUuid, vm.editorDraft.value?.clientUuid)
    }

    @Test
    fun distinguishesMutationSuccessFromListRefreshFailureAndHandlesValidationAnd409() = runBlocking {
        var failNextListLoad = false
        val api = FakeWalletApi()
        api.walletsHandler = {
            if (!failNextListLoad) {
                Response.success(listOf(walletDto(1L, "Tiền mặt", "CASH", 100_000L, archived = true)))
            } else {
                throw IOException("refresh failed")
            }
        }
        api.balancesHandler = {
            Response.success(
                FinanceWalletBalancesSummaryDto(
                    includeArchived = true,
                    walletCount = 1,
                    unavailableWalletCount = 0,
                    totalOpeningBalance = BigDecimal.valueOf(100_000L),
                    totalAssignedIncome = BigDecimal.ZERO,
                    totalAssignedExpense = BigDecimal.ZERO,
                    totalCurrentBalance = BigDecimal.valueOf(100_000L),
                    calculationStatus = "AVAILABLE",
                    wallets = listOf(balanceDto(1L, "Tiền mặt", "CASH", 100_000L, 100_000L, archived = true))
                )
            )
        }
        api.createHandler = { _, req ->
            if (req.name == "Trùng") {
                Response.error(409, """{"message":"Wallet with this name already exists"}""".toResponseBody())
            } else {
                Response.success(201, walletDto(2L, req.name, req.kind, req.openingBalance.toLong()))
            }
        }

        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val vm = RemoteFinanceWalletsViewModel(repo, { currentSession }, { currentEmail })
        vm.checkSessionAndLoad()
        val loaded = awaitState(vm) { it is RemoteFinanceWalletsUiState.Success } as RemoteFinanceWalletsUiState.Success

        // Archived wallet cannot be set as default locally or via edit draft
        val archivedWallet = loaded.items.single().metadata
        vm.setDefaultWallet(archivedWallet)
        val archivedRejected = vm.mutationPhase.value as RemoteWalletMutationPhase.Rejected
        assertEquals(409, archivedRejected.statusCode)
        assertEquals(0, api.defaultCalls)

        vm.openEditEditor(archivedWallet)
        vm.updateDraftDefault(true)
        assertFalse(vm.editorDraft.value!!.defaultWallet)
        vm.closeEditor()

        // Blank name validation blocked client-side
        vm.openCreateEditor()
        vm.updateDraftName("   ")
        vm.submitEditor()
        assertTrue(vm.mutationPhase.value is RemoteWalletMutationPhase.ValidationError)
        assertEquals(0, api.createCalls)

        // 409 duplicate name localized
        vm.updateDraftName("Trùng")
        vm.submitEditor()
        withTimeout(3_000L) {
            while (vm.mutationPhase.value !is RemoteWalletMutationPhase.Rejected) delay(10)
        }
        val conflict = vm.mutationPhase.value as RemoteWalletMutationPhase.Rejected
        assertEquals(409, conflict.statusCode)
        assertTrue(conflict.message.contains("cùng tên"))

        // Mutation succeeds (201) while list refresh fails -> mutationPhase still Success with listRefreshFailed=true
        failNextListLoad = true
        vm.updateDraftName("Ví mới ok")
        vm.submitEditor()
        withTimeout(3_000L) {
            while (!(vm.mutationPhase.value.let { it is RemoteWalletMutationPhase.Success && it.listRefreshFailed })) {
                delay(10)
            }
        }
        val phase = vm.mutationPhase.value as RemoteWalletMutationPhase.Success
        assertTrue(phase.listRefreshFailed)
        assertEquals(RemoteWalletMutationAction.CREATE, phase.action)
        assertEquals(RemoteFinanceWalletsUiState.NetworkError, vm.uiState.value)
    }

    @Test
    fun logoutAndAccountSwitchDuringMutationWipesDraftDetailPromptAndDiscardsResponse() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val api = FakeWalletApi()
        api.walletsHandler = { Response.success(listOf(walletDto(1L, "Ví 1", "CASH", 100_000L))) }
        api.balancesHandler = {
            Response.success(
                FinanceWalletBalancesSummaryDto(
                    includeArchived = true,
                    walletCount = 1,
                    unavailableWalletCount = 0,
                    totalOpeningBalance = BigDecimal.valueOf(100_000L),
                    totalAssignedIncome = BigDecimal.ZERO,
                    totalAssignedExpense = BigDecimal.ZERO,
                    totalCurrentBalance = BigDecimal.valueOf(100_000L),
                    calculationStatus = "AVAILABLE",
                    wallets = listOf(balanceDto(1L, "Ví 1", "CASH", 100_000L, 100_000L))
                )
            )
        }
        api.createHandler = { _, req ->
            gate.await()
            Response.success(201, walletDto(99L, req.name, req.kind, req.openingBalance.toLong()))
        }

        val repo = RemoteFinanceWalletRepository(api) { currentSession }
        val vm = RemoteFinanceWalletsViewModel(repo, { currentSession }, { currentEmail })

        vm.checkSessionAndLoad()
        awaitState(vm) { it is RemoteFinanceWalletsUiState.Success }

        vm.openCreateEditor()
        vm.updateDraftName("Ví đang gửi")
        vm.submitEditor()
        withTimeout(2_000L) {
            while (api.createCalls == 0) delay(10)
        }

        // Switch account while mutation is in-flight
        currentSession = session202
        currentEmail = "qa202@example.com"
        vm.checkSessionAndLoad()
        gate.complete(Unit)
        delay(50)

        assertNull(vm.editorDraft.value)
        assertNull(vm.pendingArchive.value)
        assertEquals(RemoteWalletDetailUiState.Idle, vm.detailState.value)

        // Logout clears everything cleanly
        currentSession = null
        currentEmail = null
        vm.clearForLogout()
        assertEquals(RemoteFinanceWalletsUiState.AuthenticationRequired, vm.uiState.value)
        assertNull(vm.editorDraft.value)
        assertEquals(RemoteWalletMutationPhase.Idle, vm.mutationPhase.value)
    }
}
