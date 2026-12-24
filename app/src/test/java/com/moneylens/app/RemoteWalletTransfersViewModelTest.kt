package com.moneylens.app

import com.moneylens.app.data.MAX_WALLET_TRANSFER_VND
import com.moneylens.app.data.RemoteFinanceWalletRepository
import com.moneylens.app.data.RemoteWalletTransferRepository
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.finance.ArchiveWalletDto
import com.moneylens.app.data.remote.finance.CreateWalletDto
import com.moneylens.app.data.remote.finance.CreateWalletTransferDto
import com.moneylens.app.data.remote.finance.FinanceWalletApi
import com.moneylens.app.data.remote.finance.FinanceWalletBalanceDto
import com.moneylens.app.data.remote.finance.FinanceWalletBalancesSummaryDto
import com.moneylens.app.data.remote.finance.FinanceWalletDto
import com.moneylens.app.data.remote.finance.UpdateWalletDto
import com.moneylens.app.data.remote.finance.WalletTransferApi
import com.moneylens.app.data.remote.finance.WalletTransferDto
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceWalletsUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceWalletsViewModel
import com.moneylens.app.ui.screens.finance.remote.RemoteTransferDetailUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteTransferHistoryUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteTransferSubmissionPhase
import com.moneylens.app.ui.screens.finance.remote.RemoteTransferWalletsUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteWalletTransfersViewModel
import com.moneylens.app.ui.screens.finance.remote.TransferRejectionReason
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
import java.util.concurrent.atomic.AtomicInteger

class RemoteWalletTransfersViewModelTest {

    private val session101 = AuthSessionSnapshot("jwt-101", "101", Long.MAX_VALUE)
    private val session202 = AuthSessionSnapshot("jwt-202", "202", Long.MAX_VALUE)
    private var currentSession: AuthSessionSnapshot? = session101
    private var currentEmail: String? = "qa101@example.com"

    private fun walletDto(
        id: Long,
        name: String,
        kind: String = "CASH",
        opening: Long = 500_000L,
        archived: Boolean = false
    ) = FinanceWalletDto(
        walletId = id,
        clientUuid = "11111111-1111-4111-8111-11111111111$id",
        name = name,
        kind = kind,
        openingBalance = BigDecimal.valueOf(opening),
        iconKey = "wallet",
        defaultWallet = id == 1L && !archived,
        active = !archived,
        archived = archived
    )

    private fun balanceDto(
        id: Long,
        name: String,
        kind: String = "CASH",
        opening: Long = 500_000L,
        current: Long? = opening,
        archived: Boolean = false,
        status: String = "AVAILABLE"
    ) = FinanceWalletBalanceDto(
        walletId = id,
        name = name,
        kind = kind,
        openingBalance = BigDecimal.valueOf(opening),
        totalAssignedIncome = if (status == "AVAILABLE") BigDecimal.ZERO else null,
        totalAssignedExpense = if (status == "AVAILABLE") BigDecimal.ZERO else null,
        totalIncomingTransfers = if (status == "AVAILABLE") BigDecimal.ZERO else null,
        totalOutgoingTransfers = if (status == "AVAILABLE") BigDecimal.ZERO else null,
        currentBalance = if (status == "AVAILABLE") current?.let(BigDecimal::valueOf) else null,
        assignedTransactionCount = 0L,
        defaultWallet = id == 1L && !archived,
        active = !archived,
        archived = archived,
        calculationStatus = status
    )

    private class FakeWalletApi : FinanceWalletApi {
        var walletsCalls = 0
        var balancesCalls = 0
        var walletsList = listOf<FinanceWalletDto>()
        var balancesList = listOf<FinanceWalletBalanceDto>()
        var summaryStatus = "AVAILABLE"
        var balancesHandler: (suspend (String, Boolean?) -> Response<FinanceWalletBalancesSummaryDto>)? = null
        var walletsHandler: (suspend (String, Boolean?) -> Response<List<FinanceWalletDto>>)? = null

        override suspend fun getWallets(authorization: String, includeArchived: Boolean?): Response<List<FinanceWalletDto>> {
            walletsCalls++
            return walletsHandler?.invoke(authorization, includeArchived) ?: Response.success(walletsList)
        }

        override suspend fun getWallet(authorization: String, walletId: Long) = throw UnsupportedOperationException()

        override suspend fun getWalletBalances(
            authorization: String,
            includeArchived: Boolean?
        ): Response<FinanceWalletBalancesSummaryDto> {
            balancesCalls++
            balancesHandler?.let { return it(authorization, includeArchived) }
            val unavailableCount = balancesList.count { it.calculationStatus != "AVAILABLE" }
            val effectiveStatus = if (unavailableCount > 0) "UNAVAILABLE_FRACTIONAL_AMOUNT" else summaryStatus
            return Response.success(
                FinanceWalletBalancesSummaryDto(
                    includeArchived = includeArchived ?: true,
                    walletCount = balancesList.size,
                    unavailableWalletCount = unavailableCount,
                    totalOpeningBalance = BigDecimal.valueOf(balancesList.sumOf { it.openingBalance?.toLong() ?: 0L }),
                    totalAssignedIncome = if (effectiveStatus == "AVAILABLE") BigDecimal.ZERO else null,
                    totalAssignedExpense = if (effectiveStatus == "AVAILABLE") BigDecimal.ZERO else null,
                    totalCurrentBalance = if (effectiveStatus == "AVAILABLE") {
                        BigDecimal.valueOf(balancesList.sumOf { it.currentBalance?.toLong() ?: 0L })
                    } else null,
                    calculationStatus = effectiveStatus,
                    wallets = balancesList
                )
            )
        }

        override suspend fun getWalletBalance(authorization: String, walletId: Long) = throw UnsupportedOperationException()

        override suspend fun createWallet(authorization: String, request: CreateWalletDto) = throw UnsupportedOperationException()

        override suspend fun updateWallet(authorization: String, walletId: Long, request: UpdateWalletDto) = throw UnsupportedOperationException()

        override suspend fun archiveWallet(authorization: String, walletId: Long, request: ArchiveWalletDto) = throw UnsupportedOperationException()

        override suspend fun setDefaultWallet(authorization: String, walletId: Long) = throw UnsupportedOperationException()
    }

    private class FakeTransferApi : WalletTransferApi {
        var listCalls = 0
        var detailCalls = 0
        var postCalls = 0
        val postedRequests = mutableListOf<CreateWalletTransferDto>()

        var listHandler: suspend (String, Long?) -> Response<List<WalletTransferDto>> = { _, _ ->
            Response.success(emptyList())
        }
        var detailHandler: suspend (String, Long) -> Response<WalletTransferDto> = { _, id ->
            Response.success(
                WalletTransferDto(
                    transferId = id,
                    fromWalletId = 1L,
                    toWalletId = 2L,
                    amount = BigDecimal.valueOf(50_000L),
                    clientUuid = "11111111-1111-4111-8111-111111111111",
                    note = "Detail",
                    createdAt = "2026-11-29T10:00:00Z"
                )
            )
        }
        var postHandler: suspend (String, CreateWalletTransferDto) -> Response<WalletTransferDto> = { _, req ->
            Response.success(
                201,
                WalletTransferDto(
                    transferId = 700L + postCalls,
                    fromWalletId = req.fromWalletId,
                    toWalletId = req.toWalletId,
                    amount = BigDecimal.valueOf(req.amount),
                    clientUuid = req.clientUuid,
                    note = req.note,
                    createdAt = "2026-11-29T12:00:00Z"
                )
            )
        }

        override suspend fun getWalletTransfers(authorization: String, walletId: Long?): Response<List<WalletTransferDto>> {
            listCalls++
            return listHandler(authorization, walletId)
        }

        override suspend fun getWalletTransfer(authorization: String, transferId: Long): Response<WalletTransferDto> {
            detailCalls++
            return detailHandler(authorization, transferId)
        }

        override suspend fun createWalletTransfer(
            authorization: String,
            request: CreateWalletTransferDto
        ): Response<WalletTransferDto> {
            postCalls++
            postedRequests.add(request)
            return postHandler(authorization, request)
        }
    }

    private fun createVm(
        transferApi: FakeTransferApi,
        walletApi: FakeWalletApi,
        uuidCounter: AtomicInteger = AtomicInteger(1)
    ): RemoteWalletTransfersViewModel {
        return RemoteWalletTransfersViewModel(
            transferRepository = RemoteWalletTransferRepository(transferApi) { currentSession },
            walletRepository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail },
            uuidGenerator = {
                val n = uuidCounter.getAndIncrement()
                val hex = n.toString(16).padStart(12, '0')
                "aaaaaaaa-aaaa-4aaa-8aaa-$hex"
            }
        )
    }

    private fun seedTwoActiveWallets(walletApi: FakeWalletApi, bal1: Long = 500_000L, bal2: Long = 200_000L) {
        walletApi.walletsList = listOf(
            walletDto(1L, "Tiền mặt", "CASH", bal1),
            walletDto(2L, "Ngân hàng", "BANK", bal2),
            walletDto(3L, "Ví cũ", "EWALLET", 100_000L, archived = true)
        )
        walletApi.balancesList = listOf(
            balanceDto(1L, "Tiền mặt", "CASH", bal1, bal1),
            balanceDto(2L, "Ngân hàng", "BANK", bal2, bal2),
            balanceDto(3L, "Ví cũ", "EWALLET", 100_000L, 100_000L, archived = true)
        )
    }

    private suspend fun awaitWallets(
        vm: RemoteWalletTransfersViewModel,
        predicate: (RemoteTransferWalletsUiState) -> Boolean
    ): RemoteTransferWalletsUiState = withTimeout(3_000L) {
        while (!predicate(vm.walletsState.value)) delay(10)
        vm.walletsState.value
    }

    private suspend fun awaitHistory(
        vm: RemoteWalletTransfersViewModel,
        predicate: (RemoteTransferHistoryUiState) -> Boolean
    ): RemoteTransferHistoryUiState = withTimeout(3_000L) {
        while (!predicate(vm.historyState.value)) delay(10)
        vm.historyState.value
    }

    private suspend fun awaitDetail(
        vm: RemoteWalletTransfersViewModel,
        predicate: (RemoteTransferDetailUiState) -> Boolean
    ): RemoteTransferDetailUiState = withTimeout(3_000L) {
        while (!predicate(vm.detailState.value)) delay(10)
        vm.detailState.value
    }

    private suspend fun awaitPhase(
        vm: RemoteWalletTransfersViewModel,
        predicate: (RemoteTransferSubmissionPhase) -> Boolean
    ): RemoteTransferSubmissionPhase = withTimeout(3_000L) {
        while (!predicate(vm.submissionState.value)) delay(10)
        vm.submissionState.value
    }

    @After
    fun tearDown() {
        AuthSessionStore.clear()
    }

    // 19
    @Test
    fun unauthenticatedInitialLoadMakesZeroNetworkCalls() = runBlocking {
        currentSession = null
        val transferApi = FakeTransferApi()
        val walletApi = FakeWalletApi()
        val vm = createVm(transferApi, walletApi)

        vm.checkSessionAndLoad()
        assertEquals(RemoteTransferWalletsUiState.AuthenticationRequired, vm.walletsState.value)
        assertEquals(RemoteTransferHistoryUiState.AuthenticationRequired, vm.historyState.value)
        assertEquals(0, walletApi.walletsCalls)
        assertEquals(0, transferApi.listCalls)
        assertEquals(0, transferApi.postCalls)
    }

    // 20
    @Test
    fun loadingRemoteTransfersScreenUsesGetOnlyAndNeverAutoPosts() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        val transferApi = FakeTransferApi()
        val vm = createVm(transferApi, walletApi)

        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }
        awaitHistory(vm) { it is RemoteTransferHistoryUiState.Empty }
        assertEquals(1, walletApi.walletsCalls)
        assertEquals(1, walletApi.balancesCalls)
        assertEquals(1, transferApi.listCalls)
        assertEquals(0, transferApi.postCalls)
    }

    // 21
    @Test
    fun activeOnlyPickerExcludesArchivedWhileAllWalletsRetainsArchivedForHistoryNames() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        val transferApi = FakeTransferApi().apply {
            listHandler = { _, _ ->
                Response.success(
                    listOf(
                        WalletTransferDto(
                            transferId = 90L,
                            fromWalletId = 3L,
                            toWalletId = 1L,
                            amount = BigDecimal.valueOf(50_000L),
                            clientUuid = "11111111-1111-4111-8111-111111111111",
                            note = "Từ ví lưu trữ",
                            createdAt = "2026-11-29T10:00:00Z"
                        )
                    )
                )
            }
        }
        val vm = createVm(transferApi, walletApi)

        vm.checkSessionAndLoad()
        val ready = awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready } as RemoteTransferWalletsUiState.Ready
        assertEquals(listOf(1L, 2L), ready.activeWallets.map { it.metadata.walletId })
        assertEquals(listOf(1L, 2L, 3L), ready.allWallets.map { it.metadata.walletId })

        val hist = awaitHistory(vm) { it is RemoteTransferHistoryUiState.Loaded } as RemoteTransferHistoryUiState.Loaded
        assertEquals(3L, hist.transfers[0].fromWalletId)
    }

    // 22
    @Test
    fun clientValidationBlocksMissingSameWalletNonOwnedAndArchivedWalletsWithoutPost() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        val transferApi = FakeTransferApi()
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        // Missing source
        vm.selectToWallet(2L)
        vm.updateAmountInput("10000")
        vm.requestConfirmation()
        assertTrue((vm.submissionState.value as RemoteTransferSubmissionPhase.DraftNotSubmitted).validationError != null)

        // Same wallet
        vm.selectFromWallet(2L)
        vm.requestConfirmation()
        assertTrue((vm.submissionState.value as RemoteTransferSubmissionPhase.DraftNotSubmitted).validationError!!.contains("khác nhau"))

        // Non-owned / unknown wallet id
        vm.selectFromWallet(999L)
        vm.requestConfirmation()
        assertTrue((vm.submissionState.value as RemoteTransferSubmissionPhase.DraftNotSubmitted).validationError != null)

        // Archived source wallet
        vm.selectFromWallet(3L)
        vm.requestConfirmation()
        assertTrue((vm.submissionState.value as RemoteTransferSubmissionPhase.DraftNotSubmitted).validationError!!.contains("lưu trữ"))

        // Archived destination wallet
        vm.selectFromWallet(1L)
        vm.selectToWallet(3L)
        vm.requestConfirmation()
        assertTrue((vm.submissionState.value as RemoteTransferSubmissionPhase.DraftNotSubmitted).validationError!!.contains("lưu trữ"))

        assertEquals(0, transferApi.postCalls)
    }

    // 23
    @Test
    fun clientValidationBlocksInvalidZeroNegativeDecimalExcessiveAmountAndOverlengthNote() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it, bal1 = MAX_WALLET_TRANSFER_VND) }
        val transferApi = FakeTransferApi()
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)

        for (badAmount in listOf("", "0", "-5000", "100.5", "100,5", "abc", (MAX_WALLET_TRANSFER_VND + 1L).toString())) {
            vm.updateAmountInput(badAmount)
            vm.requestConfirmation()
            val phase = vm.submissionState.value
            assertTrue("Expected DraftNotSubmitted for $badAmount", phase is RemoteTransferSubmissionPhase.DraftNotSubmitted)
            assertNotNull("Expected error for $badAmount", (phase as RemoteTransferSubmissionPhase.DraftNotSubmitted).validationError)
        }

        vm.updateAmountInput("10000")
        vm.updateNoteInput("a".repeat(501))
        vm.requestConfirmation()
        val notePhase = vm.submissionState.value as RemoteTransferSubmissionPhase.DraftNotSubmitted
        assertTrue(notePhase.validationError!!.contains("500"))
        assertEquals(0, transferApi.postCalls)
    }

    // 24
    @Test
    fun clientValidationBlocksWhenSourceOrDestinationBalanceIsFractionalOverflowOrUnavailable() = runBlocking {
        val walletApi = FakeWalletApi().apply {
            walletsList = listOf(
                walletDto(1L, "Lẻ thập phân", "CASH", 100_000L),
                walletDto(2L, "Tràn số", "BANK", 100_000L),
                walletDto(3L, "Bình thường", "EWALLET", 500_000L)
            )
            balancesList = listOf(
                balanceDto(1L, "Lẻ thập phân", "CASH", 100_000L, null, status = "UNAVAILABLE_FRACTIONAL_AMOUNT"),
                balanceDto(2L, "Tràn số", "BANK", 100_000L, null, status = "UNAVAILABLE_OVERFLOW"),
                balanceDto(3L, "Bình thường", "EWALLET", 500_000L, 500_000L, status = "AVAILABLE")
            )
        }
        val transferApi = FakeTransferApi()
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        // Fractional source
        vm.selectFromWallet(1L)
        vm.selectToWallet(3L)
        vm.updateAmountInput("10000")
        vm.requestConfirmation()
        assertTrue((vm.submissionState.value as RemoteTransferSubmissionPhase.DraftNotSubmitted).validationError!!.contains("thập phân"))

        // Overflow source
        vm.selectFromWallet(2L)
        vm.requestConfirmation()
        assertTrue((vm.submissionState.value as RemoteTransferSubmissionPhase.DraftNotSubmitted).validationError!!.contains("giới hạn"))

        // Fractional destination
        vm.selectFromWallet(3L)
        vm.selectToWallet(1L)
        vm.requestConfirmation()
        assertTrue((vm.submissionState.value as RemoteTransferSubmissionPhase.DraftNotSubmitted).validationError!!.contains("thập phân"))

        // Balances fetch failure (BalancesUnavailable)
        walletApi.balancesHandler = { _, _ -> Response.error(500, "down".toResponseBody()) }
        vm.refreshWallets()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready && !it.balancesAvailable }
        vm.selectFromWallet(3L)
        vm.selectToWallet(1L)
        vm.requestConfirmation()
        assertTrue((vm.submissionState.value as RemoteTransferSubmissionPhase.DraftNotSubmitted).validationError!!.contains("chưa khả dụng"))
        assertEquals(0, transferApi.postCalls)
    }

    // 25
    @Test
    fun clientValidationBlocksInsufficientOrNegativeSourceBalanceAndAllowsExactBalanceAndBlocksDestOverflow() = runBlocking {
        val walletApi = FakeWalletApi().apply {
            walletsList = listOf(
                walletDto(1L, "Nguồn", "CASH", 100_000L),
                walletDto(2L, "Đích", "BANK", 200_000L),
                walletDto(3L, "Âm", "CASH", 0L),
                walletDto(4L, "Gần trần", "BANK", 100_000L)
            )
            balancesList = listOf(
                balanceDto(1L, "Nguồn", "CASH", 100_000L, 100_000L),
                balanceDto(2L, "Đích", "BANK", 200_000L, 200_000L),
                balanceDto(3L, "Âm", "CASH", 0L, -5_000L),
                balanceDto(4L, "Gần trần", "BANK", 100_000L, Long.MAX_VALUE - 500L)
            )
        }
        val transferApi = FakeTransferApi()
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        // Exceeds source balance
        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("100001")
        vm.requestConfirmation()
        assertTrue((vm.submissionState.value as RemoteTransferSubmissionPhase.DraftNotSubmitted).validationError!!.contains("không đủ"))

        // Negative source balance
        vm.selectFromWallet(3L)
        vm.updateAmountInput("1")
        vm.requestConfirmation()
        assertTrue((vm.submissionState.value as RemoteTransferSubmissionPhase.DraftNotSubmitted).validationError!!.contains("không đủ"))

        // Destination overflow
        vm.selectFromWallet(1L)
        vm.selectToWallet(4L)
        vm.updateAmountInput("1000")
        vm.requestConfirmation()
        assertTrue((vm.submissionState.value as RemoteTransferSubmissionPhase.DraftNotSubmitted).validationError!!.contains("vượt giới hạn"))

        // Exact balance allowed into confirmation
        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("100000")
        vm.requestConfirmation()
        assertTrue(vm.submissionState.value is RemoteTransferSubmissionPhase.ConfirmationPending)
        assertEquals(0, transferApi.postCalls)
    }

    // 26
    @Test
    fun explicitConfirmationRequiredBeforePostAndDismissReturnsToDraft() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        val transferApi = FakeTransferApi()
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("50000")
        vm.updateNoteInput("  Tiền ăn  ")

        // Calling confirmAndSendTransfer directly without ConfirmationPending does nothing
        vm.confirmAndSendTransfer()
        assertEquals(0, transferApi.postCalls)

        vm.requestConfirmation()
        val pending = vm.submissionState.value as RemoteTransferSubmissionPhase.ConfirmationPending
        assertEquals(50_000L, pending.summary.amount)
        assertEquals("Tiền ăn", pending.summary.normalizedNote)
        assertEquals(0, transferApi.postCalls)

        vm.dismissConfirmation()
        assertTrue(vm.submissionState.value is RemoteTransferSubmissionPhase.DraftNotSubmitted)
        assertEquals(0, transferApi.postCalls)
    }

    // 27
    @Test
    fun confirmAndSendSuccessInvalidatesAndReloadsServerBalancesAndHistory() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it, bal1 = 500_000L, bal2 = 200_000L) }
        val transferApi = FakeTransferApi()
        val versionBefore = RemoteFinanceWalletRepository.currentInvalidationVersion()
        var currentHistory = emptyList<WalletTransferDto>()

        transferApi.listHandler = { _, _ -> Response.success(currentHistory) }
        transferApi.postHandler = { _, req ->
            // Simulate server updating balances & history after commit
            walletApi.balancesList = listOf(
                balanceDto(1L, "Tiền mặt", "CASH", 500_000L, 400_000L),
                balanceDto(2L, "Ngân hàng", "BANK", 200_000L, 300_000L),
                balanceDto(3L, "Ví cũ", "EWALLET", 100_000L, 100_000L, archived = true)
            )
            val created = WalletTransferDto(
                transferId = 777L,
                fromWalletId = req.fromWalletId,
                toWalletId = req.toWalletId,
                amount = BigDecimal.valueOf(req.amount),
                clientUuid = req.clientUuid,
                note = req.note,
                createdAt = "2026-11-29T12:30:00Z"
            )
            currentHistory = listOf(created)
            Response.success(201, created)
        }

        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("100000")
        vm.updateNoteInput("Quỹ chung")
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()

        val success = awaitPhase(vm) {
            it is RemoteTransferSubmissionPhase.ConfirmedSuccess && !it.balanceRefreshPending
        } as RemoteTransferSubmissionPhase.ConfirmedSuccess

        assertEquals(777L, success.transfer.transferId)
        assertFalse(success.idempotencyReplayed)
        assertNull(success.balanceRefreshError)
        assertTrue(RemoteFinanceWalletRepository.currentInvalidationVersion() > versionBefore)

        val reloadedWallets = vm.walletsState.value as RemoteTransferWalletsUiState.Ready
        assertEquals(400_000L, reloadedWallets.activeWallets.first { it.metadata.walletId == 1L }.balance?.currentBalance)
        assertEquals(300_000L, reloadedWallets.activeWallets.first { it.metadata.walletId == 2L }.balance?.currentBalance)

        val reloadedHistory = awaitHistory(vm) { it is RemoteTransferHistoryUiState.Loaded } as RemoteTransferHistoryUiState.Loaded
        assertEquals(listOf(777L), reloadedHistory.transfers.map { it.transferId })
    }

    // 28
    @Test
    fun postSuccessWhenBalanceReloadFailsPreservesSuccessAndNeverComputesLocalBalance() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it, bal1 = 500_000L, bal2 = 200_000L) }
        val transferApi = FakeTransferApi().apply {
            postHandler = { _, req ->
                walletApi.balancesHandler = { _, _ -> Response.error(503, "balance calc down".toResponseBody()) }
                Response.success(
                    201,
                    WalletTransferDto(
                        transferId = 801L,
                        fromWalletId = req.fromWalletId,
                        toWalletId = req.toWalletId,
                        amount = BigDecimal.valueOf(req.amount),
                        clientUuid = req.clientUuid,
                        note = req.note,
                        createdAt = "2026-11-29T12:30:00Z"
                    )
                )
            }
        }
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("100000")
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()

        val success = awaitPhase(vm) {
            it is RemoteTransferSubmissionPhase.ConfirmedSuccess && !it.balanceRefreshPending
        } as RemoteTransferSubmissionPhase.ConfirmedSuccess

        assertEquals(801L, success.transfer.transferId)
        assertNotNull(success.balanceRefreshError)
        val walletsReady = vm.walletsState.value as RemoteTransferWalletsUiState.Ready
        assertFalse(walletsReady.balancesAvailable)
        assertNull(walletsReady.activeWallets[0].balance)
    }

    // 29
    @Test
    fun completedDraftCannotBeResentUntilStartNewDraftGeneratesFreshUuid() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        val transferApi = FakeTransferApi()
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        val firstUuid = vm.draft.value.clientUuid
        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("50000")
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()
        awaitPhase(vm) { it is RemoteTransferSubmissionPhase.ConfirmedSuccess && !it.balanceRefreshPending }
        assertEquals(1, transferApi.postCalls)

        // Attempt to re-confirm or re-send completed draft must be blocked
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()
        assertEquals(1, transferApi.postCalls)
        assertTrue(vm.submissionState.value is RemoteTransferSubmissionPhase.ConfirmedSuccess)

        // Starting new draft clears amount/note and generates a new UUID
        vm.startNewDraft()
        val newDraft = vm.draft.value
        assertNotEquals(firstUuid, newDraft.clientUuid)
        assertEquals("", newDraft.amountInput)
        assertEquals("", newDraft.noteInput)
        assertTrue(vm.submissionState.value is RemoteTransferSubmissionPhase.DraftNotSubmitted)
    }

    // 30
    @Test
    fun doubleTapConfirmAndSendWhileSendingExecutesExactlyOnePost() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val transferApi = FakeTransferApi().apply {
            postHandler = { _, req ->
                entered.complete(Unit)
                gate.await()
                Response.success(
                    201,
                    WalletTransferDto(1L, req.fromWalletId, req.toWalletId, BigDecimal.valueOf(req.amount), req.clientUuid, req.note, "2026-11-29T12:00:00Z")
                )
            }
        }
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("50000")
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()
        entered.await()

        assertTrue(vm.submissionState.value is RemoteTransferSubmissionPhase.Sending)
        // Second tap while Sending must be ignored
        vm.confirmAndSendTransfer()
        vm.requestConfirmation()

        gate.complete(Unit)
        awaitPhase(vm) { it is RemoteTransferSubmissionPhase.ConfirmedSuccess }
        assertEquals(1, transferApi.postCalls)
    }

    // 31
    @Test
    fun uncertainTimeoutTransitionsToUncertainOutcomePreservesUuidAndNeverAutoRetries() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        val transferApi = FakeTransferApi().apply {
            postHandler = { _, _ -> throw IOException("SocketTimeoutException") }
        }
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        val originalUuid = vm.draft.value.clientUuid
        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("50000")
        vm.updateNoteInput("Đồng bộ")
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()

        val uncertain = awaitPhase(vm) { it is RemoteTransferSubmissionPhase.UncertainOutcome } as RemoteTransferSubmissionPhase.UncertainOutcome
        assertEquals(originalUuid, uncertain.clientUuid)
        assertEquals(originalUuid, vm.draft.value.clientUuid)
        assertEquals(1, transferApi.postCalls)
    }

    // 32
    @Test
    fun explicitRetryAfterUncertainOutcomeKeepsExactSameUuidAndHandlesIdempotentReplay() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        var attempt = 0
        val transferApi = FakeTransferApi().apply {
            postHandler = { _, req ->
                attempt++
                if (attempt == 1) {
                    throw IOException("SocketTimeoutException")
                }
                Response.success(
                    WalletTransferDto(
                        transferId = 900L,
                        fromWalletId = req.fromWalletId,
                        toWalletId = req.toWalletId,
                        amount = BigDecimal.valueOf(req.amount),
                        clientUuid = req.clientUuid,
                        note = req.note,
                        createdAt = "2026-11-29T12:00:00Z"
                    ),
                    okhttp3.Headers.headersOf("Idempotency-Replayed", "true")
                )
            }
        }
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        val originalUuid = vm.draft.value.clientUuid
        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("50000")
        vm.updateNoteInput("Đồng bộ")
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()
        awaitPhase(vm) { it is RemoteTransferSubmissionPhase.UncertainOutcome }

        // Explicit retry with identical payload keeps exact same UUID
        vm.requestConfirmation()
        val pending = vm.submissionState.value as RemoteTransferSubmissionPhase.ConfirmationPending
        assertEquals(originalUuid, pending.summary.clientUuid)

        vm.confirmAndSendTransfer()
        val replayed = awaitPhase(vm) {
            it is RemoteTransferSubmissionPhase.ConfirmedSuccess && !it.balanceRefreshPending
        } as RemoteTransferSubmissionPhase.ConfirmedSuccess
        assertTrue(replayed.idempotencyReplayed)
        assertEquals(2, transferApi.postCalls)
        assertEquals(originalUuid, transferApi.postedRequests[0].clientUuid)
        assertEquals(originalUuid, transferApi.postedRequests[1].clientUuid)
    }

    // 33
    @Test
    fun semanticEditAfterAttemptGeneratesNewUuidWhileWhitespaceOnlyNoteEditPreservesUuid() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        val transferApi = FakeTransferApi().apply {
            postHandler = { _, _ -> throw IOException("timeout") }
        }
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        val uuid1 = vm.draft.value.clientUuid
        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("50000")
        vm.updateNoteInput("Note A")
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()
        awaitPhase(vm) { it is RemoteTransferSubmissionPhase.UncertainOutcome }

        // Whitespace-only edit keeps exact same UUID because normalized note is unchanged
        vm.updateNoteInput("  Note A  ")
        assertEquals(uuid1, vm.draft.value.clientUuid)

        // Changing normalized note generates NEW UUID
        vm.updateNoteInput("Note B")
        val uuid2 = vm.draft.value.clientUuid
        assertNotEquals(uuid1, uuid2)
        assertTrue(vm.submissionState.value is RemoteTransferSubmissionPhase.DraftNotSubmitted)

        // Trigger another uncertain attempt with uuid2, then change amount -> uuid3
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()
        awaitPhase(vm) { it is RemoteTransferSubmissionPhase.UncertainOutcome }
        vm.updateAmountInput("60000")
        val uuid3 = vm.draft.value.clientUuid
        assertNotEquals(uuid2, uuid3)
    }

    // 34
    @Test
    fun explicitReconciliationHandlesFoundAndNotFoundInHistoryCleanly() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        var serverCommitted = false
        val transferApi = FakeTransferApi().apply {
            postHandler = { _, _ -> throw IOException("timeout") }
            listHandler = { _, _ ->
                if (!serverCommitted) {
                    Response.success(emptyList())
                } else {
                    Response.success(
                        listOf(
                            WalletTransferDto(
                                transferId = 955L,
                                fromWalletId = 1L,
                                toWalletId = 2L,
                                amount = BigDecimal.valueOf(50_000L),
                                clientUuid = postedRequests.first().clientUuid,
                                note = null,
                                createdAt = "2026-11-29T12:00:00Z"
                            )
                        )
                    )
                }
            }
        }
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        val uuid = vm.draft.value.clientUuid
        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("50000")
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()
        awaitPhase(vm) { it is RemoteTransferSubmissionPhase.UncertainOutcome }

        // First reconciliation: not found in history
        vm.reconcileUncertainTransfer()
        val notFound = awaitPhase(vm) { it is RemoteTransferSubmissionPhase.ExplicitlyReconciled } as RemoteTransferSubmissionPhase.ExplicitlyReconciled
        assertNull(notFound.foundTransfer)
        assertEquals(uuid, notFound.clientUuid)
        assertEquals(1, transferApi.postCalls)

        // Second reconciliation after server actually committed: found + reloads & locks draft
        serverCommitted = true
        vm.reconcileUncertainTransfer()
        val found = awaitPhase(vm) {
            it is RemoteTransferSubmissionPhase.ExplicitlyReconciled && it.foundTransfer != null
        } as RemoteTransferSubmissionPhase.ExplicitlyReconciled
        assertEquals(955L, found.foundTransfer?.transferId)

        // Cannot re-send reconciled completed draft
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()
        assertEquals(1, transferApi.postCalls)
    }

    // 35
    @Test
    fun serverRejections409And429And500MapToConfirmedRejectedWithoutAutoRetry() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        var nextCode = 409
        val transferApi = FakeTransferApi().apply {
            postHandler = { _, _ ->
                when (nextCode) {
                    409 -> Response.error(409, """{"message":"Insufficient balance in source wallet"}""".toResponseBody())
                    429 -> Response.error(429, """{"message":"Rate limit"}""".toResponseBody())
                    else -> Response.error(500, """{"message":"Server error"}""".toResponseBody())
                }
            }
        }
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("50000")

        nextCode = 409
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()
        val r409 = awaitPhase(vm) { it is RemoteTransferSubmissionPhase.ConfirmedRejected } as RemoteTransferSubmissionPhase.ConfirmedRejected
        assertEquals(TransferRejectionReason.CONFLICT, r409.reason)
        assertFalse(r409.allowSameUuidRetry)
        assertEquals(1, transferApi.postCalls)

        nextCode = 429
        vm.regenerateClientUuid()
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()
        val r429 = awaitPhase(vm) { it is RemoteTransferSubmissionPhase.ConfirmedRejected } as RemoteTransferSubmissionPhase.ConfirmedRejected
        assertEquals(TransferRejectionReason.RATE_LIMITED, r429.reason)
        assertTrue(r429.allowSameUuidRetry)
        assertEquals(2, transferApi.postCalls)

        nextCode = 500
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()
        val r500 = awaitPhase(vm) { it is RemoteTransferSubmissionPhase.ConfirmedRejected } as RemoteTransferSubmissionPhase.ConfirmedRejected
        assertEquals(TransferRejectionReason.SERVER_ERROR, r500.reason)
        assertEquals(500, r500.statusCode)
        assertTrue(r500.allowSameUuidRetry)
        assertEquals(3, transferApi.postCalls)
    }

    // 36
    @Test
    fun historyWalletFilterAndTransferDetailLoadAndErrorRecoveryWork() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        val transferApi = FakeTransferApi().apply {
            listHandler = { _, filterWalletId ->
                when (filterWalletId) {
                    2L -> Response.success(
                        listOf(
                            WalletTransferDto(22L, 1L, 2L, BigDecimal.valueOf(30_000L), "11111111-1111-4111-8111-111111111111", null, "2026-11-29T10:00:00Z")
                        )
                    )
                    null -> Response.success(emptyList())
                    else -> Response.error(404, "not found".toResponseBody())
                }
            }
            detailHandler = { _, id ->
                if (id == 22L) {
                    Response.success(
                        WalletTransferDto(22L, 1L, 2L, BigDecimal.valueOf(30_000L), "11111111-1111-4111-8111-111111111111", "Chi tiết", "2026-11-29T10:00:00Z")
                    )
                } else {
                    Response.error(404, "missing".toResponseBody())
                }
            }
        }
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitHistory(vm) { it is RemoteTransferHistoryUiState.Empty }

        vm.selectHistoryWalletFilter(2L)
        val filtered = awaitHistory(vm) { it is RemoteTransferHistoryUiState.Loaded } as RemoteTransferHistoryUiState.Loaded
        assertEquals(2L, filtered.selectedWalletId)
        assertEquals(listOf(22L), filtered.transfers.map { it.transferId })

        vm.loadTransferDetail(22L)
        val detail = awaitDetail(vm) { it is RemoteTransferDetailUiState.Loaded } as RemoteTransferDetailUiState.Loaded
        assertEquals("Chi tiết", detail.transfer.note)

        vm.loadTransferDetail(999L)
        awaitDetail(vm) { it is RemoteTransferDetailUiState.NotFound }
        vm.dismissTransferDetail()
        assertEquals(RemoteTransferDetailUiState.Idle, vm.detailState.value)
    }

    // 37
    @Test
    fun accountSwitchAndLogoutWipeInMemoryDraftAndDiscardInFlightPost() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val transferApi = FakeTransferApi().apply {
            postHandler = { _, req ->
                entered.complete(Unit)
                gate.await()
                Response.success(
                    201,
                    WalletTransferDto(999L, req.fromWalletId, req.toWalletId, BigDecimal.valueOf(req.amount), req.clientUuid, req.note, "2026-11-29T12:00:00Z")
                )
            }
        }
        val vm = createVm(transferApi, walletApi)
        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("50000")
        val uuid101 = vm.draft.value.clientUuid
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()
        entered.await()

        // Switch session while POST is in-flight
        currentSession = session202
        currentEmail = "qa202@example.com"
        gate.complete(Unit)

        val phase = awaitPhase(vm) { it is RemoteTransferSubmissionPhase.SessionChanged }
        assertTrue(phase is RemoteTransferSubmissionPhase.SessionChanged)
        assertNotEquals(uuid101, vm.draft.value.clientUuid)
        assertNull(vm.draft.value.fromWalletId)
        assertEquals("", vm.draft.value.amountInput)

        // Logout clears everything cleanly
        currentSession = null
        vm.clearForLogout()
        assertEquals(RemoteTransferWalletsUiState.AuthenticationRequired, vm.walletsState.value)
        assertEquals(RemoteTransferHistoryUiState.AuthenticationRequired, vm.historyState.value)
        assertTrue(vm.submissionState.value is RemoteTransferSubmissionPhase.DraftNotSubmitted)
    }

    // 38
    @Test
    fun viewModelTransfersNeverMutateLocalFinanceStoreOrTransactionStore() = runBlocking {
        val (_, localTx, localFinance) = setupTestLocalStores()
        val transfersBefore = localFinance.state.transfers.toList()
        val walletsBefore = localFinance.state.wallets.toList()
        val assignmentsBefore = localFinance.state.assignments.toMap()
        val txBefore = localTx.transactions.toList()

        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it) }
        val transferApi = FakeTransferApi()
        val vm = createVm(transferApi, walletApi)

        vm.checkSessionAndLoad()
        awaitWallets(vm) { it is RemoteTransferWalletsUiState.Ready }

        vm.selectFromWallet(1L)
        vm.selectToWallet(2L)
        vm.updateAmountInput("50000")
        vm.updateNoteInput("Remote only")
        vm.requestConfirmation()
        vm.confirmAndSendTransfer()
        awaitPhase(vm) { it is RemoteTransferSubmissionPhase.ConfirmedSuccess && !it.balanceRefreshPending }

        assertEquals(transfersBefore, localFinance.state.transfers)
        assertEquals(walletsBefore, localFinance.state.wallets)
        assertEquals(assignmentsBefore, localFinance.state.assignments)
        assertEquals(txBefore, localTx.transactions)
        assertEquals(0, localFinance.assignTransactionCallCount)
        assertEquals(0, localTx.insertCallCount)
        assertEquals(0, localTx.saveCallCount)
        assertEquals(0, localTx.deleteCallCount)
    }

    // 39
    @Test
    fun remoteTransferSuccessTriggersRemoteFinanceWalletsViewModelBalanceReload() = runBlocking {
        val walletApi = FakeWalletApi().also { seedTwoActiveWallets(it, bal1 = 500_000L, bal2 = 200_000L) }
        val transferApi = FakeTransferApi().apply {
            postHandler = { _, req ->
                walletApi.balancesList = listOf(
                    balanceDto(1L, "Tiền mặt", "CASH", 500_000L, 420_000L),
                    balanceDto(2L, "Ngân hàng", "BANK", 200_000L, 280_000L),
                    balanceDto(3L, "Ví cũ", "EWALLET", 100_000L, 100_000L, archived = true)
                )
                Response.success(
                    201,
                    WalletTransferDto(
                        transferId = 888L,
                        fromWalletId = req.fromWalletId,
                        toWalletId = req.toWalletId,
                        amount = BigDecimal.valueOf(req.amount),
                        clientUuid = req.clientUuid,
                        note = req.note,
                        createdAt = "2026-11-29T12:45:00Z"
                    )
                )
            }
        }
        val walletsVm = RemoteFinanceWalletsViewModel(
            repository = RemoteFinanceWalletRepository(walletApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail }
        )
        walletsVm.checkSessionAndLoad()
        withTimeout(3_000L) {
            while (walletsVm.uiState.value !is RemoteFinanceWalletsUiState.Success) delay(10)
        }
        val beforeTotal = (walletsVm.uiState.value as RemoteFinanceWalletsUiState.Success).items
            .first { it.metadata.walletId == 1L }.balance?.currentBalance
        assertEquals(500_000L, beforeTotal)

        val transferVm = createVm(transferApi, walletApi)
        transferVm.checkSessionAndLoad()
        awaitWallets(transferVm) { it is RemoteTransferWalletsUiState.Ready }
        transferVm.selectFromWallet(1L)
        transferVm.selectToWallet(2L)
        transferVm.updateAmountInput("80000")
        transferVm.requestConfirmation()
        transferVm.confirmAndSendTransfer()
        awaitPhase(transferVm) { it is RemoteTransferSubmissionPhase.ConfirmedSuccess && !it.balanceRefreshPending }

        withTimeout(3_000L) {
            while (true) {
                val st = walletsVm.uiState.value as? RemoteFinanceWalletsUiState.Success
                val bal1 = st?.items?.firstOrNull { it.metadata.walletId == 1L }?.balance?.currentBalance
                if (bal1 == 420_000L) break
                delay(10)
            }
        }
        val after = walletsVm.uiState.value as RemoteFinanceWalletsUiState.Success
        assertEquals(420_000L, after.items.first { it.metadata.walletId == 1L }.balance?.currentBalance)
        assertEquals(280_000L, after.items.first { it.metadata.walletId == 2L }.balance?.currentBalance)
    }
}
