package com.moneylens.app

import com.moneylens.app.data.AssignmentMutationAction
import com.moneylens.app.data.RemoteFinanceWalletRepository
import com.moneylens.app.data.RemoteTransactionWalletRepository
import com.moneylens.app.data.RemoteWalletKind
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.finance.ArchiveWalletDto
import com.moneylens.app.data.remote.finance.AssignTransactionWalletRequestDto
import com.moneylens.app.data.remote.finance.CreateWalletDto
import com.moneylens.app.data.remote.finance.FinanceWalletApi
import com.moneylens.app.data.remote.finance.FinanceWalletBalanceDto
import com.moneylens.app.data.remote.finance.FinanceWalletBalancesSummaryDto
import com.moneylens.app.data.remote.finance.FinanceWalletDto
import com.moneylens.app.data.remote.finance.TransactionWalletApi
import com.moneylens.app.data.remote.finance.TransactionWalletDto
import com.moneylens.app.data.remote.finance.UpdateWalletDto
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceWalletsUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceWalletsViewModel
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionWalletUiState
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionWalletViewModel
import com.moneylens.app.ui.screens.transaction.remote.RemoteWalletAssignmentMutationUiState
import com.moneylens.app.ui.screens.transaction.remote.RemoteWalletOptionsUiState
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

class RemoteTransactionWalletViewModelTest {

    private val session101 = AuthSessionSnapshot("jwt-101", "101", Long.MAX_VALUE)
    private val session202 = AuthSessionSnapshot("jwt-202", "202", Long.MAX_VALUE)
    private var currentSession: AuthSessionSnapshot? = session101
    private var currentEmail: String? = "qa101@example.com"

    private fun walletDto(
        id: Long,
        name: String,
        kind: String = "CASH",
        opening: Long = 1_000_000L,
        defaultWallet: Boolean = false,
        archived: Boolean = false
    ) = FinanceWalletDto(
        walletId = id,
        clientUuid = "11111111-1111-4111-8111-11111111111$id",
        name = name,
        kind = kind,
        openingBalance = BigDecimal.valueOf(opening),
        iconKey = "wallet",
        defaultWallet = defaultWallet,
        active = !archived,
        archived = archived
    )

    private fun balanceDto(
        id: Long,
        name: String,
        kind: String = "CASH",
        opening: Long = 1_000_000L,
        current: Long? = opening,
        defaultWallet: Boolean = false,
        archived: Boolean = false
    ) = FinanceWalletBalanceDto(
        walletId = id,
        name = name,
        kind = kind,
        openingBalance = BigDecimal.valueOf(opening),
        totalAssignedIncome = BigDecimal.ZERO,
        totalAssignedExpense = BigDecimal.ZERO,
        totalIncomingTransfers = BigDecimal.ZERO,
        totalOutgoingTransfers = BigDecimal.ZERO,
        currentBalance = current?.let(BigDecimal::valueOf),
        assignedTransactionCount = 0L,
        defaultWallet = defaultWallet,
        active = !archived,
        archived = archived,
        calculationStatus = "AVAILABLE"
    )

    private class FakeAssignmentApi : TransactionWalletApi {
        var getCalls = 0
        var putCalls = 0
        var deleteCalls = 0

        var getHandler: suspend (String, Long) -> Response<TransactionWalletDto> = { _, txId ->
            Response.success(TransactionWalletDto(transactionId = txId, assigned = false))
        }
        var putHandler: suspend (String, Long, AssignTransactionWalletRequestDto) -> Response<TransactionWalletDto> = { _, txId, req ->
            Response.success(
                TransactionWalletDto(
                    transactionId = txId,
                    assigned = true,
                    walletId = req.walletId,
                    walletName = "Ví #${req.walletId}",
                    walletKind = "CASH",
                    walletActive = true,
                    walletArchived = false
                )
            )
        }
        var deleteHandler: suspend (String, Long) -> Response<Unit> = { _, _ ->
            Response.success(204, Unit)
        }

        override suspend fun getTransactionWallet(authorization: String, transactionId: Long): Response<TransactionWalletDto> {
            getCalls++
            return getHandler(authorization, transactionId)
        }

        override suspend fun assignTransactionWallet(
            authorization: String,
            transactionId: Long,
            request: AssignTransactionWalletRequestDto
        ): Response<TransactionWalletDto> {
            putCalls++
            return putHandler(authorization, transactionId, request)
        }

        override suspend fun unassignTransactionWallet(authorization: String, transactionId: Long): Response<Unit> {
            deleteCalls++
            return deleteHandler(authorization, transactionId)
        }
    }

    private class FakeWalletApi : FinanceWalletApi {
        var walletsCalls = 0
        var balancesCalls = 0
        var walletsHandler: suspend (String, Boolean?) -> Response<List<FinanceWalletDto>> = { _, _ ->
            Response.success(emptyList())
        }
        var balancesHandler: suspend (String, Boolean?) -> Response<FinanceWalletBalancesSummaryDto> = { _, _ ->
            Response.success(
                FinanceWalletBalancesSummaryDto(
                    includeArchived = false,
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

        override suspend fun getWallets(authorization: String, includeArchived: Boolean?): Response<List<FinanceWalletDto>> {
            walletsCalls++
            return walletsHandler(authorization, includeArchived)
        }

        override suspend fun getWallet(authorization: String, walletId: Long) = throw UnsupportedOperationException()

        override suspend fun getWalletBalances(authorization: String, includeArchived: Boolean?): Response<FinanceWalletBalancesSummaryDto> {
            balancesCalls++
            return balancesHandler(authorization, includeArchived)
        }

        override suspend fun getWalletBalance(authorization: String, walletId: Long) = throw UnsupportedOperationException()

        override suspend fun createWallet(authorization: String, request: CreateWalletDto) = throw UnsupportedOperationException()

        override suspend fun updateWallet(authorization: String, walletId: Long, request: UpdateWalletDto) = throw UnsupportedOperationException()

        override suspend fun archiveWallet(authorization: String, walletId: Long, request: ArchiveWalletDto) = throw UnsupportedOperationException()

        override suspend fun setDefaultWallet(authorization: String, walletId: Long) = throw UnsupportedOperationException()
    }

    private suspend fun awaitAssignment(
        vm: RemoteTransactionWalletViewModel,
        predicate: (RemoteTransactionWalletUiState) -> Boolean
    ): RemoteTransactionWalletUiState = withTimeout(3_000L) {
        while (!predicate(vm.assignmentState.value)) {
            delay(10)
        }
        vm.assignmentState.value
    }

    private suspend fun awaitOptions(
        vm: RemoteTransactionWalletViewModel,
        predicate: (RemoteWalletOptionsUiState) -> Boolean
    ): RemoteWalletOptionsUiState = withTimeout(3_000L) {
        while (!predicate(vm.walletOptionsState.value)) {
            delay(10)
        }
        vm.walletOptionsState.value
    }

    private suspend fun awaitMutation(
        vm: RemoteTransactionWalletViewModel,
        predicate: (RemoteWalletAssignmentMutationUiState) -> Boolean
    ): RemoteWalletAssignmentMutationUiState = withTimeout(3_000L) {
        while (!predicate(vm.mutationState.value)) {
            delay(10)
        }
        vm.mutationState.value
    }

    @After
    fun tearDown() {
        AuthSessionStore.clear()
    }

    // 20
    @Test
    fun initialLoadUnauthenticatedDoesNotCallNetwork() = runBlocking {
        currentSession = null
        val assignApi = FakeAssignmentApi()
        val walletApi = FakeWalletApi()
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.loadAssignment(105L)
        vm.openWalletPicker()
        assertEquals(RemoteTransactionWalletUiState.AuthenticationRequired, vm.assignmentState.value)
        assertEquals(RemoteWalletOptionsUiState.AuthenticationRequired, vm.walletOptionsState.value)
        assertEquals(0, assignApi.getCalls)
        assertEquals(0, assignApi.putCalls)
        assertEquals(0, assignApi.deleteCalls)
        assertEquals(0, walletApi.walletsCalls)
    }

    // 21
    @Test
    fun loadAssignmentSuccessNeverAutoAssignsDefaultWalletWhenUnassigned() = runBlocking {
        val assignApi = FakeAssignmentApi()
        val walletApi = FakeWalletApi().apply {
            walletsHandler = { _, _ ->
                Response.success(listOf(walletDto(1L, "Ví mặc định", defaultWallet = true)))
            }
            balancesHandler = { _, _ ->
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = false,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(1_000_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(1L, "Ví mặc định", defaultWallet = true))
                    )
                )
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.loadAssignment(105L)
        val loaded = awaitAssignment(vm) { it is RemoteTransactionWalletUiState.Loaded } as RemoteTransactionWalletUiState.Loaded
        assertFalse(loaded.assignment.assigned)
        assertNull(loaded.assignment.walletId)
        assertEquals(0, assignApi.putCalls)
        assertEquals(0, assignApi.deleteCalls)
    }

    // 22
    @Test
    fun openingWalletPickerFiltersOutArchivedWalletsAndRetainsActiveOnly() = runBlocking {
        val assignApi = FakeAssignmentApi()
        val walletApi = FakeWalletApi().apply {
            walletsHandler = { _, _ ->
                Response.success(
                    listOf(
                        walletDto(1L, "Tiền mặt", "CASH", 500_000L, archived = false),
                        walletDto(2L, "Ví lưu trữ", "BANK", 200_000L, archived = true),
                        walletDto(3L, "MoMo", "EWALLET", 300_000L, archived = false)
                    )
                )
            }
            balancesHandler = { _, _ ->
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = true,
                        walletCount = 3,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(1_000_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(
                            balanceDto(1L, "Tiền mặt", "CASH", 500_000L, archived = false),
                            balanceDto(2L, "Ví lưu trữ", "BANK", 200_000L, archived = true),
                            balanceDto(3L, "MoMo", "EWALLET", 300_000L, archived = false)
                        )
                    )
                )
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.openWalletPicker()
        val ready = awaitOptions(vm) { it is RemoteWalletOptionsUiState.Ready } as RemoteWalletOptionsUiState.Ready
        assertEquals(listOf(1L, 3L), ready.options.map { it.wallet.walletId })
        assertTrue(ready.options.none { it.wallet.archived })
    }

    // 23
    @Test
    fun openingWalletPickerWhenBalancesUnavailableStillAllowsSelectingActiveWalletMetadata() = runBlocking {
        val assignApi = FakeAssignmentApi()
        val walletApi = FakeWalletApi().apply {
            walletsHandler = { _, _ ->
                Response.success(listOf(walletDto(1L, "Tiền mặt", "CASH", 500_000L)))
            }
            balancesHandler = { _, _ ->
                Response.error(500, "balances down".toResponseBody())
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.openWalletPicker()
        val ready = awaitOptions(vm) { it is RemoteWalletOptionsUiState.Ready } as RemoteWalletOptionsUiState.Ready
        assertFalse(ready.balancesAvailable)
        assertEquals(1, ready.options.size)
        assertEquals("Tiền mặt", ready.options[0].wallet.name)
        assertNull(ready.options[0].balance)
    }

    // 24
    @Test
    fun selectingWalletRequiresExplicitConfirmationBeforeCallingPut() = runBlocking {
        val assignApi = FakeAssignmentApi()
        val walletApi = FakeWalletApi().apply {
            walletsHandler = { _, _ -> Response.success(listOf(walletDto(10L, "Tiền mặt"))) }
            balancesHandler = { _, _ ->
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = false,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(1_000_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(10L, "Tiền mặt"))
                    )
                )
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.loadAssignment(105L)
        awaitAssignment(vm) { it is RemoteTransactionWalletUiState.Loaded }
        vm.openWalletPicker()
        val ready = awaitOptions(vm) { it is RemoteWalletOptionsUiState.Ready } as RemoteWalletOptionsUiState.Ready

        vm.requestAssignConfirmation(ready.options.first().wallet)
        assertTrue(vm.mutationState.value is RemoteWalletAssignmentMutationUiState.ConfirmingAssign)
        assertEquals(0, assignApi.putCalls)

        vm.dismissConfirmation()
        assertEquals(RemoteWalletAssignmentMutationUiState.Idle, vm.mutationState.value)
        assertEquals(0, assignApi.putCalls)
    }

    // 25
    @Test
    fun confirmAssignExecutesPutOnceReloadsGetAndUpdatesUiState() = runBlocking {
        var assignedOnServer = false
        val assignApi = FakeAssignmentApi().apply {
            getHandler = { _, txId ->
                if (!assignedOnServer) {
                    Response.success(TransactionWalletDto(txId, false))
                } else {
                    Response.success(TransactionWalletDto(txId, true, 10L, "Tiền mặt", "CASH", true, false))
                }
            }
            putHandler = { _, txId, req ->
                assignedOnServer = true
                Response.success(TransactionWalletDto(txId, true, req.walletId, "Tiền mặt", "CASH", true, false))
            }
        }
        val walletApi = FakeWalletApi().apply {
            walletsHandler = { _, _ -> Response.success(listOf(walletDto(10L, "Tiền mặt"))) }
            balancesHandler = { _, _ ->
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = false,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(1_000_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(10L, "Tiền mặt"))
                    )
                )
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.loadAssignment(105L)
        awaitAssignment(vm) { it is RemoteTransactionWalletUiState.Loaded }
        vm.openWalletPicker()
        val ready = awaitOptions(vm) { it is RemoteWalletOptionsUiState.Ready } as RemoteWalletOptionsUiState.Ready

        vm.requestAssignConfirmation(ready.options.first().wallet)
        vm.confirmAssign(105L)

        val success = awaitMutation(vm) { it is RemoteWalletAssignmentMutationUiState.Success } as RemoteWalletAssignmentMutationUiState.Success
        assertTrue(success.assignment.assigned)
        assertEquals(10L, success.assignment.walletId)
        assertEquals(1, assignApi.putCalls)
        assertEquals(2, assignApi.getCalls)

        val loaded = vm.assignmentState.value as RemoteTransactionWalletUiState.Loaded
        assertEquals("Tiền mặt", loaded.assignment.walletName)
    }

    // 26
    @Test
    fun reassigningFromArchivedWalletShowsArchivedBadgeAndAllowsReassigningToActiveWallet() = runBlocking {
        var currentWalletId = 19L
        val assignApi = FakeAssignmentApi().apply {
            getHandler = { _, txId ->
                if (currentWalletId == 19L) {
                    Response.success(TransactionWalletDto(txId, true, 19L, "Ví cũ", "BANK", false, true))
                } else {
                    Response.success(TransactionWalletDto(txId, true, 20L, "Ví mới", "EWALLET", true, false))
                }
            }
            putHandler = { _, txId, req ->
                currentWalletId = req.walletId
                Response.success(TransactionWalletDto(txId, true, 20L, "Ví mới", "EWALLET", true, false))
            }
        }
        val walletApi = FakeWalletApi().apply {
            walletsHandler = { _, _ ->
                Response.success(
                    listOf(
                        walletDto(19L, "Ví cũ", "BANK", archived = true),
                        walletDto(20L, "Ví mới", "EWALLET", archived = false)
                    )
                )
            }
            balancesHandler = { _, _ ->
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = true,
                        walletCount = 2,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(2_000_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(2_000_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(
                            balanceDto(19L, "Ví cũ", "BANK", archived = true),
                            balanceDto(20L, "Ví mới", "EWALLET", archived = false)
                        )
                    )
                )
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.loadAssignment(105L)
        val initial = awaitAssignment(vm) { it is RemoteTransactionWalletUiState.Loaded } as RemoteTransactionWalletUiState.Loaded
        assertEquals(true, initial.assignment.walletArchived)

        vm.openWalletPicker()
        val ready = awaitOptions(vm) { it is RemoteWalletOptionsUiState.Ready } as RemoteWalletOptionsUiState.Ready
        assertEquals(listOf(20L), ready.options.map { it.wallet.walletId })

        vm.requestAssignConfirmation(ready.options.single().wallet)
        vm.confirmAssign(105L)
        val updated = awaitMutation(vm) { it is RemoteWalletAssignmentMutationUiState.Success } as RemoteWalletAssignmentMutationUiState.Success
        assertEquals(20L, updated.assignment.walletId)
        assertEquals(RemoteWalletKind.EWALLET, updated.assignment.walletKind)
        assertEquals(false, updated.assignment.walletArchived)
    }

    // 27
    @Test
    fun unassignRequiresExplicitConfirmationAndExecutesDeleteOnceWithGetReload() = runBlocking {
        var assigned = true
        val assignApi = FakeAssignmentApi().apply {
            getHandler = { _, txId ->
                if (assigned) {
                    Response.success(TransactionWalletDto(txId, true, 10L, "Tiền mặt", "CASH", true, false))
                } else {
                    Response.success(TransactionWalletDto(txId, false))
                }
            }
            deleteHandler = { _, _ ->
                assigned = false
                Response.success(204, Unit)
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(FakeWalletApi()) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.loadAssignment(105L)
        awaitAssignment(vm) { it is RemoteTransactionWalletUiState.Loaded }

        vm.requestUnassignConfirmation()
        assertTrue(vm.mutationState.value is RemoteWalletAssignmentMutationUiState.ConfirmingUnassign)
        assertEquals(0, assignApi.deleteCalls)

        vm.confirmUnassign(105L)
        val done = awaitMutation(vm) { it is RemoteWalletAssignmentMutationUiState.Success } as RemoteWalletAssignmentMutationUiState.Success
        assertFalse(done.assignment.assigned)
        assertNull(done.assignment.walletId)
        assertEquals(1, assignApi.deleteCalls)
        assertEquals(2, assignApi.getCalls)
    }

    // 28
    @Test
    fun doubleTapConfirmAssignOrUnassignWhileInProgressPreventsDuplicateMutation() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val assignApi = FakeAssignmentApi().apply {
            putHandler = { _, txId, req ->
                entered.complete(Unit)
                gate.await()
                Response.success(TransactionWalletDto(txId, true, req.walletId, "Tiền mặt", "CASH", true, false))
            }
            getHandler = { _, txId ->
                if (putCalls == 0) Response.success(TransactionWalletDto(txId, false))
                else Response.success(TransactionWalletDto(txId, true, 10L, "Tiền mặt", "CASH", true, false))
            }
        }
        val walletApi = FakeWalletApi().apply {
            walletsHandler = { _, _ -> Response.success(listOf(walletDto(10L, "Tiền mặt"))) }
            balancesHandler = { _, _ ->
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = false,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(1_000_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(10L, "Tiền mặt"))
                    )
                )
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.loadAssignment(105L)
        awaitAssignment(vm) { it is RemoteTransactionWalletUiState.Loaded }
        vm.openWalletPicker()
        val ready = awaitOptions(vm) { it is RemoteWalletOptionsUiState.Ready } as RemoteWalletOptionsUiState.Ready

        vm.requestAssignConfirmation(ready.options.first().wallet)
        vm.confirmAssign(105L)
        entered.await()

        // Second tap while in progress must be ignored
        vm.confirmAssign(105L)
        vm.confirmUnassign(105L)
        gate.complete(Unit)

        awaitMutation(vm) { it is RemoteWalletAssignmentMutationUiState.Success }
        assertEquals(1, assignApi.putCalls)
        assertEquals(0, assignApi.deleteCalls)
    }

    // 29
    @Test
    fun putTimeoutShowsUncertainStateAndExplicitReconcileUsesGetOnlyWithoutAutoRetry() = runBlocking {
        var serverCommitted = false
        val assignApi = FakeAssignmentApi().apply {
            getHandler = { _, txId ->
                if (serverCommitted) {
                    Response.success(TransactionWalletDto(txId, true, 10L, "Tiền mặt", "CASH", true, false))
                } else {
                    Response.success(TransactionWalletDto(txId, false))
                }
            }
            putHandler = { _, _, _ ->
                serverCommitted = true
                throw IOException("Read timed out")
            }
        }
        val walletApi = FakeWalletApi().apply {
            walletsHandler = { _, _ -> Response.success(listOf(walletDto(10L, "Tiền mặt"))) }
            balancesHandler = { _, _ ->
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = false,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(1_000_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(10L, "Tiền mặt"))
                    )
                )
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.loadAssignment(105L)
        awaitAssignment(vm) { it is RemoteTransactionWalletUiState.Loaded }
        vm.openWalletPicker()
        val ready = awaitOptions(vm) { it is RemoteWalletOptionsUiState.Ready } as RemoteWalletOptionsUiState.Ready

        vm.requestAssignConfirmation(ready.options.first().wallet)
        vm.confirmAssign(105L)

        val uncertain = awaitMutation(vm) { it is RemoteWalletAssignmentMutationUiState.UncertainTimeout }
            as RemoteWalletAssignmentMutationUiState.UncertainTimeout
        assertEquals(AssignmentMutationAction.ASSIGN, uncertain.action)
        assertEquals(1, assignApi.putCalls)

        // Explicit reconcile performs GET only and syncs server truth
        vm.reconcileAfterUncertainMutation(105L)
        val synced = awaitMutation(vm) { it is RemoteWalletAssignmentMutationUiState.Success } as RemoteWalletAssignmentMutationUiState.Success
        assertEquals(1, assignApi.putCalls)
        assertEquals(2, assignApi.getCalls)
        assertTrue(synced.assignment.assigned)
        assertEquals(10L, synced.assignment.walletId)
        assertTrue((vm.assignmentState.value as RemoteTransactionWalletUiState.Loaded).assignment.assigned)
    }

    // 30
    @Test
    fun deleteTimeoutShowsUncertainStateAndExplicitReconcileUsesGetOnlyWithoutAutoRetry() = runBlocking {
        var assignedOnServer = true
        val assignApi = FakeAssignmentApi().apply {
            getHandler = { _, txId ->
                if (assignedOnServer) {
                    Response.success(TransactionWalletDto(txId, true, 10L, "Tiền mặt", "CASH", true, false))
                } else {
                    Response.success(TransactionWalletDto(txId, false))
                }
            }
            deleteHandler = { _, _ ->
                assignedOnServer = false
                throw IOException("Connection reset")
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(FakeWalletApi()) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.loadAssignment(105L)
        awaitAssignment(vm) { it is RemoteTransactionWalletUiState.Loaded }
        vm.requestUnassignConfirmation()
        vm.confirmUnassign(105L)

        val uncertain = awaitMutation(vm) { it is RemoteWalletAssignmentMutationUiState.UncertainTimeout }
            as RemoteWalletAssignmentMutationUiState.UncertainTimeout
        assertEquals(AssignmentMutationAction.UNASSIGN, uncertain.action)
        assertEquals(1, assignApi.deleteCalls)

        vm.reconcileAfterUncertainMutation(105L)
        val synced = awaitMutation(vm) { it is RemoteWalletAssignmentMutationUiState.Success } as RemoteWalletAssignmentMutationUiState.Success
        assertEquals(1, assignApi.deleteCalls)
        assertEquals(2, assignApi.getCalls)
        assertFalse(synced.assignment.assigned)
    }

    // 31
    @Test
    fun postMutationReloadFailedExposesReconcileAndSyncsViaGet() = runBlocking {
        var getAttempt = 0
        val assignApi = FakeAssignmentApi().apply {
            getHandler = { _, txId ->
                getAttempt++
                when (getAttempt) {
                    1 -> Response.success(TransactionWalletDto(txId, false))
                    2 -> Response.error(500, "err".toResponseBody())
                    else -> Response.success(TransactionWalletDto(txId, true, 10L, "Tiền mặt", "CASH", true, false))
                }
            }
            putHandler = { _, txId, req ->
                Response.success(TransactionWalletDto(txId, true, req.walletId, "Tiền mặt", "CASH", true, false))
            }
        }
        val walletApi = FakeWalletApi().apply {
            walletsHandler = { _, _ -> Response.success(listOf(walletDto(10L, "Tiền mặt"))) }
            balancesHandler = { _, _ ->
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = false,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(1_000_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(10L, "Tiền mặt"))
                    )
                )
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.loadAssignment(105L)
        awaitAssignment(vm) { it is RemoteTransactionWalletUiState.Loaded }
        vm.openWalletPicker()
        val ready = awaitOptions(vm) { it is RemoteWalletOptionsUiState.Ready } as RemoteWalletOptionsUiState.Ready

        vm.requestAssignConfirmation(ready.options.first().wallet)
        vm.confirmAssign(105L)

        val pending = awaitMutation(vm) { it is RemoteWalletAssignmentMutationUiState.PostMutationReloadPending }
        assertTrue(pending is RemoteWalletAssignmentMutationUiState.PostMutationReloadPending)
        assertEquals(1, assignApi.putCalls)

        vm.reconcileAfterUncertainMutation(105L)
        val ok = awaitMutation(vm) { it is RemoteWalletAssignmentMutationUiState.Success } as RemoteWalletAssignmentMutationUiState.Success
        assertEquals(1, assignApi.putCalls)
        assertEquals(10L, ok.assignment.walletId)
    }

    // 32
    @Test
    fun conflict409AndNotFound404AndForbidden403MapToClearVietnameseMessagesWithoutClearingPriorAssignmentOrRetrying() = runBlocking {
        var mode = 409
        val assignApi = FakeAssignmentApi().apply {
            getHandler = { _, txId ->
                Response.success(TransactionWalletDto(txId, true, 10L, "Ví hiện tại", "CASH", true, false))
            }
            putHandler = { _, _, _ ->
                when (mode) {
                    409 -> Response.error(409, """{"message":"Archived wallet"}""".toResponseBody())
                    404 -> Response.error(404, "not found".toResponseBody())
                    else -> Response.error(403, "forbidden".toResponseBody())
                }
            }
        }
        val walletApi = FakeWalletApi().apply {
            walletsHandler = { _, _ -> Response.success(listOf(walletDto(20L, "Ví đích"))) }
            balancesHandler = { _, _ ->
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = false,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(1_000_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(balanceDto(20L, "Ví đích"))
                    )
                )
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.loadAssignment(105L)
        awaitAssignment(vm) { it is RemoteTransactionWalletUiState.Loaded }
        vm.openWalletPicker()
        val ready = awaitOptions(vm) { it is RemoteWalletOptionsUiState.Ready } as RemoteWalletOptionsUiState.Ready

        mode = 409
        vm.requestAssignConfirmation(ready.options.first().wallet)
        vm.confirmAssign(105L)
        val conflict = awaitMutation(vm) { it is RemoteWalletAssignmentMutationUiState.Conflict } as RemoteWalletAssignmentMutationUiState.Conflict
        assertTrue(conflict.message.contains("lưu trữ"))
        assertEquals(10L, (vm.assignmentState.value as RemoteTransactionWalletUiState.Loaded).assignment.walletId)

        mode = 404
        vm.requestAssignConfirmation(ready.options.first().wallet)
        vm.confirmAssign(105L)
        assertEquals(RemoteWalletAssignmentMutationUiState.NotFound, awaitMutation(vm) { it == RemoteWalletAssignmentMutationUiState.NotFound })

        mode = 403
        vm.requestAssignConfirmation(ready.options.first().wallet)
        vm.confirmAssign(105L)
        assertEquals(RemoteWalletAssignmentMutationUiState.Forbidden, awaitMutation(vm) { it == RemoteWalletAssignmentMutationUiState.Forbidden })
        assertEquals(3, assignApi.putCalls)
    }

    // 33
    @Test
    fun staleSlowGetResponseDiscardedWhenNewerLoadStarts() = runBlocking {
        val call1Entered = CompletableDeferred<Unit>()
        val slowGate = CompletableDeferred<Unit>()
        val assignApi = FakeAssignmentApi().apply {
            getHandler = { _, txId ->
                if (txId == 101L) {
                    call1Entered.complete(Unit)
                    slowGate.await()
                    Response.success(TransactionWalletDto(101L, true, 1L, "Ví cũ 101", "CASH", true, false))
                } else {
                    Response.success(TransactionWalletDto(102L, true, 2L, "Ví mới 102", "BANK", true, false))
                }
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(FakeWalletApi()) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.loadAssignment(101L)
        call1Entered.await()
        vm.loadAssignment(102L)
        val latest = awaitAssignment(vm) { it is RemoteTransactionWalletUiState.Loaded } as RemoteTransactionWalletUiState.Loaded
        assertEquals(102L, latest.assignment.transactionId)
        assertEquals(2L, latest.assignment.walletId)

        slowGate.complete(Unit)
        delay(50)
        val afterSlow = vm.assignmentState.value as RemoteTransactionWalletUiState.Loaded
        assertEquals(102L, afterSlow.assignment.transactionId)
        assertEquals(2L, afterSlow.assignment.walletId)
    }

    // 34
    @Test
    fun logoutAndAccountSwitchDuringInFlightMutationOrLoadClearsAllInMemoryState() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val assignApi = FakeAssignmentApi().apply {
            getHandler = { auth, txId ->
                if (auth == "Bearer jwt-101") {
                    Response.success(TransactionWalletDto(txId, true, 10L, "Ví User A", "CASH", true, false))
                } else {
                    Response.success(TransactionWalletDto(txId, false))
                }
            }
            putHandler = { _, txId, req ->
                entered.complete(Unit)
                gate.await()
                Response.success(TransactionWalletDto(txId, true, req.walletId, "Ví User A", "CASH", true, false))
            }
        }
        val walletApi = FakeWalletApi().apply {
            walletsHandler = { auth, _ ->
                if (auth == "Bearer jwt-101") Response.success(listOf(walletDto(10L, "Ví User A")))
                else Response.success(listOf(walletDto(20L, "Ví User B")))
            }
            balancesHandler = { auth, _ ->
                val dto = if (auth == "Bearer jwt-101") balanceDto(10L, "Ví User A") else balanceDto(20L, "Ví User B")
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = false,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.ZERO,
                        totalCurrentBalance = BigDecimal.valueOf(1_000_000L),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(dto)
                    )
                )
            }
        }
        val vm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        vm.loadAssignment(105L)
        awaitAssignment(vm) { it is RemoteTransactionWalletUiState.Loaded }
        vm.openWalletPicker()
        val readyA = awaitOptions(vm) { it is RemoteWalletOptionsUiState.Ready } as RemoteWalletOptionsUiState.Ready

        vm.requestAssignConfirmation(readyA.options.first().wallet)
        vm.confirmAssign(105L)
        entered.await()

        // Account switch mid-flight
        currentSession = session202
        currentEmail = "qa202@example.com"
        gate.complete(Unit)

        val switchedMutation = awaitMutation(vm) { it == RemoteWalletAssignmentMutationUiState.SessionChanged }
        assertEquals(RemoteWalletAssignmentMutationUiState.SessionChanged, switchedMutation)
        assertEquals(RemoteTransactionWalletUiState.SessionChanged, vm.assignmentState.value)
        assertEquals(RemoteWalletOptionsUiState.Idle, vm.walletOptionsState.value)

        // Logout wipes everything cleanly
        currentSession = null
        currentEmail = null
        vm.clearForLogout()
        assertEquals(RemoteTransactionWalletUiState.AuthenticationRequired, vm.assignmentState.value)
        assertEquals(RemoteWalletOptionsUiState.AuthenticationRequired, vm.walletOptionsState.value)
    }

    // 35
    @Test
    fun successfulAssignmentMutationTriggersRemoteFinanceWalletsViewModelRefreshWithoutLocalMutation() = runBlocking {
        val (_, localTx, localFinance) = setupTestLocalStores()
        val localWalletsBefore = localFinance.state.wallets.toList()
        val localAssignmentsBefore = localFinance.state.assignments.toMap()

        var assigned = false
        val assignApi = FakeAssignmentApi().apply {
            getHandler = { _, txId ->
                if (assigned) {
                    Response.success(TransactionWalletDto(txId, true, 10L, "Tiền mặt", "CASH", true, false))
                } else {
                    Response.success(TransactionWalletDto(txId, false))
                }
            }
            putHandler = { _, txId, req ->
                assigned = true
                Response.success(TransactionWalletDto(txId, true, req.walletId, "Tiền mặt", "CASH", true, false))
            }
        }
        val walletApi = FakeWalletApi().apply {
            walletsHandler = { _, _ -> Response.success(listOf(walletDto(10L, "Tiền mặt", opening = 1_000_000L))) }
            balancesHandler = { _, _ ->
                val currentBal = if (assigned) 850_000L else 1_000_000L
                val expense = if (assigned) 150_000L else 0L
                Response.success(
                    FinanceWalletBalancesSummaryDto(
                        includeArchived = true,
                        walletCount = 1,
                        unavailableWalletCount = 0,
                        totalOpeningBalance = BigDecimal.valueOf(1_000_000L),
                        totalAssignedIncome = BigDecimal.ZERO,
                        totalAssignedExpense = BigDecimal.valueOf(expense),
                        totalCurrentBalance = BigDecimal.valueOf(currentBal),
                        calculationStatus = "AVAILABLE",
                        wallets = listOf(
                            FinanceWalletBalanceDto(
                                walletId = 10L,
                                name = "Tiền mặt",
                                kind = "CASH",
                                openingBalance = BigDecimal.valueOf(1_000_000L),
                                totalAssignedIncome = BigDecimal.ZERO,
                                totalAssignedExpense = BigDecimal.valueOf(expense),
                                totalIncomingTransfers = BigDecimal.ZERO,
                                totalOutgoingTransfers = BigDecimal.ZERO,
                                currentBalance = BigDecimal.valueOf(currentBal),
                                assignedTransactionCount = if (assigned) 1L else 0L,
                                defaultWallet = false,
                                active = true,
                                archived = false,
                                calculationStatus = "AVAILABLE"
                            )
                        )
                    )
                )
            }
        }

        val sharedWalletRepo = RemoteFinanceWalletRepository(walletApi) { currentSession }
        val walletsVm = RemoteFinanceWalletsViewModel(
            repository = sharedWalletRepo,
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )
        val assignmentVm = RemoteTransactionWalletViewModel(
            repository = RemoteTransactionWalletRepository(assignApi) { currentSession },
            walletRepository = sharedWalletRepo,
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )

        walletsVm.checkSessionAndLoad()
        val beforeAssign = withTimeout(3_000L) {
            while (walletsVm.uiState.value !is RemoteFinanceWalletsUiState.Success) delay(10)
            walletsVm.uiState.value as RemoteFinanceWalletsUiState.Success
        }
        assertEquals(1_000_000L, beforeAssign.summary.totalCurrentBalance)

        assignmentVm.loadAssignment(105L)
        awaitAssignment(assignmentVm) { it is RemoteTransactionWalletUiState.Loaded }
        assignmentVm.openWalletPicker()
        val ready = awaitOptions(assignmentVm) { it is RemoteWalletOptionsUiState.Ready } as RemoteWalletOptionsUiState.Ready

        assignmentVm.requestAssignConfirmation(ready.options.first().wallet)
        assignmentVm.confirmAssign(105L)
        awaitMutation(assignmentVm) { it is RemoteWalletAssignmentMutationUiState.Success }

        val afterAssign = withTimeout(3_000L) {
            while (true) {
                val s = walletsVm.uiState.value
                if (s is RemoteFinanceWalletsUiState.Success && s.summary.totalCurrentBalance == 850_000L) {
                    return@withTimeout s
                }
                delay(10)
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }
        assertEquals(850_000L, afterAssign.summary.totalCurrentBalance)
        assertEquals(localWalletsBefore, localFinance.state.wallets)
        assertEquals(localAssignmentsBefore, localFinance.state.assignments)
        assertEquals(0, localFinance.assignTransactionCallCount)
        assertEquals(0, localTx.insertCallCount)
        assertEquals(0, localTx.saveCallCount)
        assertEquals(0, localTx.deleteCallCount)
    }
}
