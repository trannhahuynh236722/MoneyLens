package com.moneylens.app

import androidx.compose.ui.graphics.Color
import com.moneylens.app.data.FinanceCategory
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.RemoteCategoryOwnership
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteFinanceCategoryRepository
import com.moneylens.app.data.allCategories
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.builtInCategories
import com.moneylens.app.data.defaultExpenseName
import com.moneylens.app.data.remote.finance.ArchiveCategoryDto
import com.moneylens.app.data.remote.finance.CreateCategoryDto
import com.moneylens.app.data.remote.finance.FinanceCategoryApi
import com.moneylens.app.data.remote.finance.FinanceCategoryDto
import com.moneylens.app.data.remote.finance.UpdateCategoryDto
import com.moneylens.app.ui.screens.finance.categoryBackgrounds
import com.moneylens.app.ui.screens.finance.remote.RemoteCategoryEditorMode
import com.moneylens.app.ui.screens.finance.remote.RemoteCategoryMutationAction
import com.moneylens.app.ui.screens.finance.remote.RemoteCategoryMutationPhase
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceCategoriesUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceCategoriesViewModel
import com.moneylens.app.ui.screens.finance.remote.parseRemoteCategoryColor
import com.moneylens.app.ui.screens.finance.remote.remoteCategoryAssetName
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import java.io.IOException

class RemoteFinanceCategoriesViewModelTest {

    private val session101 = AuthSessionSnapshot("token-101", "101", Long.MAX_VALUE)
    private val session202 = AuthSessionSnapshot("token-202", "202", Long.MAX_VALUE)
    private var currentSession: AuthSessionSnapshot? = session101
    private var currentEmail: String? = "qa.finance101@example.com"

    private val systemExpense = FinanceCategoryDto(
        categoryId = 10L,
        ownership = "SYSTEM",
        systemCategory = true,
        name = "Ăn uống (Server)",
        type = "EXPENSE",
        iconKey = "food",
        colorHex = "#FFE9CF",
        defaultCategory = true,
        active = true,
        archived = false
    )

    private val userExpense = FinanceCategoryDto(
        categoryId = 11L,
        ownership = "USER",
        systemCategory = false,
        name = "Cà phê QA",
        type = "EXPENSE",
        iconKey = "bag",
        colorHex = "#E3F1FF",
        defaultCategory = false,
        active = true,
        archived = false
    )

    private val userArchivedIncome = FinanceCategoryDto(
        categoryId = 13L,
        ownership = "USER",
        systemCategory = false,
        name = "Thu nhập phụ cũ",
        type = "INCOME",
        iconKey = "unsupported_server_icon",
        colorHex = null,
        defaultCategory = false,
        active = false,
        archived = true
    )

    private open class FakeCategoryApi : FinanceCategoryApi {
        var getCalls = 0
        var createCalls = 0
        var updateCalls = 0
        var archiveCalls = 0
        val createdRequests = mutableListOf<CreateCategoryDto>()
        val updatedRequests = mutableListOf<Pair<Long, UpdateCategoryDto>>()
        val archiveRequests = mutableListOf<Pair<Long, ArchiveCategoryDto>>()

        var handler: suspend (String) -> Response<List<FinanceCategoryDto>> = {
            Response.success(emptyList())
        }
        var createHandler: suspend (String, CreateCategoryDto) -> Response<FinanceCategoryDto> = { _, _ ->
            Response.error(500, "unconfigured".toResponseBody())
        }
        var updateHandler: suspend (String, Long, UpdateCategoryDto) -> Response<FinanceCategoryDto> = { _, _, _ ->
            Response.error(500, "unconfigured".toResponseBody())
        }
        var archiveHandler: suspend (String, Long, ArchiveCategoryDto) -> Response<FinanceCategoryDto> = { _, _, _ ->
            Response.error(500, "unconfigured".toResponseBody())
        }

        override suspend fun getCategories(
            authorization: String,
            type: String?,
            includeArchived: Boolean?
        ): Response<List<FinanceCategoryDto>> {
            getCalls++
            return handler(authorization)
        }

        override suspend fun createCategory(
            authorization: String,
            request: CreateCategoryDto
        ): Response<FinanceCategoryDto> {
            createCalls++
            createdRequests.add(request)
            return createHandler(authorization, request)
        }

        override suspend fun updateCategory(
            authorization: String,
            categoryId: Long,
            request: UpdateCategoryDto
        ): Response<FinanceCategoryDto> {
            updateCalls++
            updatedRequests.add(categoryId to request)
            return updateHandler(authorization, categoryId, request)
        }

        override suspend fun archiveCategory(
            authorization: String,
            categoryId: Long,
            request: ArchiveCategoryDto
        ): Response<FinanceCategoryDto> {
            archiveCalls++
            archiveRequests.add(categoryId to request)
            return archiveHandler(authorization, categoryId, request)
        }
    }

    private suspend fun awaitState(
        vm: RemoteFinanceCategoriesViewModel,
        predicate: (RemoteFinanceCategoriesUiState) -> Boolean
    ): RemoteFinanceCategoriesUiState = withTimeout(3_000L) {
        while (!predicate(vm.uiState.value)) {
            delay(10L)
        }
        vm.uiState.value
    }

    @After
    fun tearDown() {
        AuthSessionStore.clear()
    }

    @Test
    fun initialStateIsIdleAndNoCallWhenUnauthenticated() = runBlocking {
        currentSession = null
        val api = FakeCategoryApi()
        val repo = RemoteFinanceCategoryRepository(api) { currentSession }
        val vm = RemoteFinanceCategoriesViewModel(repo, { currentSession }, { currentEmail })

        assertEquals(RemoteFinanceCategoriesUiState.Idle, vm.uiState.value)
        vm.checkSessionAndLoad()
        assertEquals(RemoteFinanceCategoriesUiState.AuthenticationRequired, vm.uiState.value)
        assertEquals(0, api.getCalls)
    }

    @Test
    fun loadsSystemPersonalAndArchivedCategoriesWithOwnershipMetadata() = runBlocking {
        val api = FakeCategoryApi().apply {
            handler = { Response.success(listOf(systemExpense, userExpense, userArchivedIncome)) }
        }
        val repo = RemoteFinanceCategoryRepository(api) { currentSession }
        val vm = RemoteFinanceCategoriesViewModel(repo, { currentSession }, { currentEmail })

        vm.checkSessionAndLoad()
        val state = awaitState(vm) { it is RemoteFinanceCategoriesUiState.Success }
        val success = state as RemoteFinanceCategoriesUiState.Success

        assertEquals("qa.finance101@example.com", success.userEmail)
        assertEquals(3, success.categories.size)

        assertTrue(success.categories[0].systemCategory)
        assertEquals(RemoteCategoryOwnership.SYSTEM, success.categories[0].ownership)
        assertTrue(success.categories[0].defaultCategory)

        assertFalse(success.categories[1].systemCategory)
        assertEquals(RemoteCategoryOwnership.USER, success.categories[1].ownership)

        assertTrue(success.categories[2].archived)
        assertFalse(success.categories[2].active)
        assertEquals(RemoteCategoryType.INCOME, success.categories[2].type)
    }

    @Test
    fun emptyListProducesEmptyStateWithoutModifyingLocalFinanceStore() = runBlocking {
        val (_, _, finStore) = setupTestLocalStores()
        val initialLocalCategories = finStore.state.categories.toList()

        val api = FakeCategoryApi().apply { handler = { Response.success(emptyList()) } }
        val repo = RemoteFinanceCategoryRepository(api) { currentSession }
        val vm = RemoteFinanceCategoriesViewModel(repo, { currentSession }, { currentEmail })

        vm.checkSessionAndLoad()
        val state = awaitState(vm) { it is RemoteFinanceCategoriesUiState.Empty }

        assertEquals(RemoteFinanceCategoriesUiState.Empty, state)
        assertEquals(initialLocalCategories, finStore.state.categories)
        assertEquals(builtInCategories(), finStore.state.categories)
    }

    @Test
    fun explicitRetryRecoversAfterNetworkAndServerErrors() = runBlocking {
        var attempt = 0
        val api = FakeCategoryApi().apply {
            handler = {
                attempt++
                when (attempt) {
                    1 -> throw IOException("Connection refused")
                    2 -> Response.error(500, "Server error".toResponseBody())
                    else -> Response.success(listOf(systemExpense))
                }
            }
        }
        val repo = RemoteFinanceCategoryRepository(api) { currentSession }
        val vm = RemoteFinanceCategoriesViewModel(repo, { currentSession }, { currentEmail })

        vm.checkSessionAndLoad()
        assertEquals(
            RemoteFinanceCategoriesUiState.NetworkError,
            awaitState(vm) { it is RemoteFinanceCategoriesUiState.NetworkError }
        )

        vm.retry()
        assertEquals(
            RemoteFinanceCategoriesUiState.ServerError(500),
            awaitState(vm) { it is RemoteFinanceCategoriesUiState.ServerError }
        )

        vm.retry()
        val finalState = awaitState(vm) { it is RemoteFinanceCategoriesUiState.Success }
        assertEquals(1, (finalState as RemoteFinanceCategoriesUiState.Success).categories.size)
        assertEquals(3, api.getCalls)
    }

    @Test
    fun forbiddenAndUnauthorizedProduceExplicitUiStates() = runBlocking {
        val api403 = FakeCategoryApi().apply {
            handler = { Response.error(403, "Forbidden".toResponseBody()) }
        }
        val vm403 = RemoteFinanceCategoriesViewModel(
            RemoteFinanceCategoryRepository(api403) { currentSession },
            { currentSession },
            { currentEmail }
        )
        vm403.checkSessionAndLoad()
        assertEquals(
            RemoteFinanceCategoriesUiState.Forbidden,
            awaitState(vm403) { it is RemoteFinanceCategoriesUiState.Forbidden }
        )

        val api401 = FakeCategoryApi().apply {
            handler = { Response.error(401, "Unauthorized".toResponseBody()) }
        }
        val vm401 = RemoteFinanceCategoriesViewModel(
            RemoteFinanceCategoryRepository(api401) { currentSession },
            { currentSession },
            { currentEmail }
        )
        vm401.checkSessionAndLoad()
        assertEquals(
            RemoteFinanceCategoriesUiState.AuthenticationRequired,
            awaitState(vm401) { it is RemoteFinanceCategoriesUiState.AuthenticationRequired }
        )
    }

    @Test
    fun logoutWhileLoadedAndDuringInFlightClearsRemoteStateOnly() = runBlocking {
        val (_, _, finStore) = setupTestLocalStores()
        val initialFinanceState = finStore.state

        val startedCall = CompletableDeferred<Unit>()
        val releaseCall = CompletableDeferred<Unit>()
        val api = FakeCategoryApi().apply {
            handler = {
                startedCall.complete(Unit)
                releaseCall.await()
                Response.success(listOf(systemExpense, userExpense))
            }
        }
        val repo = RemoteFinanceCategoryRepository(api) { currentSession }
        val vm = RemoteFinanceCategoriesViewModel(repo, { currentSession }, { currentEmail })

        vm.checkSessionAndLoad()
        startedCall.await()
        awaitState(vm) { it is RemoteFinanceCategoriesUiState.Loading }

        currentSession = null
        currentEmail = null
        vm.clearForLogout()
        releaseCall.complete(Unit)
        delay(50L)

        assertEquals(RemoteFinanceCategoriesUiState.AuthenticationRequired, vm.uiState.value)
        assertEquals(initialFinanceState, finStore.state)
    }

    @Test
    fun accountSwitchDuringInFlightDiscardsUserAResponseAndLoadsUserB() = runBlocking {
        val startedA = CompletableDeferred<Unit>()
        val gateA = CompletableDeferred<Unit>()
        val api = FakeCategoryApi().apply {
            handler = { auth ->
                if (auth == "Bearer token-101") {
                    startedA.complete(Unit)
                    gateA.await()
                    Response.success(listOf(userExpense))
                } else {
                    Response.success(listOf(systemExpense))
                }
            }
        }
        val repo = RemoteFinanceCategoryRepository(api) { currentSession }
        val vm = RemoteFinanceCategoriesViewModel(repo, { currentSession }, { currentEmail })

        vm.checkSessionAndLoad()
        startedA.await()

        currentSession = session202
        currentEmail = "qa.finance202@example.com"
        vm.checkSessionAndLoad()
        awaitState(vm) { it is RemoteFinanceCategoriesUiState.Success }

        gateA.complete(Unit)
        delay(50L)

        val state = vm.uiState.value
        assertTrue(state is RemoteFinanceCategoriesUiState.Success)
        val success = state as RemoteFinanceCategoriesUiState.Success
        assertEquals(listOf(10L), success.categories.map { it.categoryId })
        assertEquals("qa.finance202@example.com", success.userEmail)
    }

    @Test
    fun staleSlowResponseIsIgnoredInFavorOfNewerRequest() = runBlocking {
        val slowStarted = CompletableDeferred<Unit>()
        val slowGate = CompletableDeferred<Unit>()
        var call = 0
        val api = FakeCategoryApi().apply {
            handler = {
                call++
                if (call == 1) {
                    slowStarted.complete(Unit)
                    slowGate.await()
                    Response.success(listOf(userExpense))
                } else {
                    Response.success(listOf(systemExpense))
                }
            }
        }
        val repo = RemoteFinanceCategoryRepository(api) { currentSession }
        val vm = RemoteFinanceCategoriesViewModel(repo, { currentSession }, { currentEmail })

        vm.refresh()
        slowStarted.await()
        vm.refresh()

        val fresh = awaitState(vm) { it is RemoteFinanceCategoriesUiState.Success } as RemoteFinanceCategoriesUiState.Success
        assertEquals(listOf(10L), fresh.categories.map { it.categoryId })

        slowGate.complete(Unit)
        delay(50L)

        val afterLate = vm.uiState.value as RemoteFinanceCategoriesUiState.Success
        assertEquals(listOf(10L), afterLate.categories.map { it.categoryId })
    }

    @Test
    fun remoteIconAndColorFallbacksHandleUnsupportedServerValuesSafely() {
        assertEquals("50d64.svg", remoteCategoryAssetName("food"))
        assertEquals("ff415.svg", remoteCategoryAssetName("unsupported_server_icon"))
        assertEquals("ff415.svg", remoteCategoryAssetName(null))

        assertEquals(Color(0xFFFFE9CF), parseRemoteCategoryColor("#FFE9CF", 10L))
        assertEquals(categoryBackgrounds[3], parseRemoteCategoryColor(null, 10L))
        assertEquals(categoryBackgrounds[3], parseRemoteCategoryColor("bad-hex", 10L))
    }

    @Test
    fun localCategoryActionsAndDomainBehaviorRemainUnchangedAfterRemoteLoad() = runBlocking {
        val (_, txStore, finStore) = setupTestLocalStores()
        val initialBuiltIns = finStore.state.categories.toList()

        val api = FakeCategoryApi().apply {
            handler = { Response.success(listOf(systemExpense, userExpense)) }
        }
        val repo = RemoteFinanceCategoryRepository(api) { currentSession }
        val vm = RemoteFinanceCategoriesViewModel(repo, { currentSession }, { currentEmail })

        vm.checkSessionAndLoad()
        awaitState(vm) { it is RemoteFinanceCategoriesUiState.Success }

        // Remote load did not alter built-in local categories or default local category IDs
        assertEquals(initialBuiltIns, finStore.state.categories)
        assertEquals("food", finStore.state.defaultExpenseCategoryId)
        assertEquals("Ăn uống", finStore.state.defaultExpenseName(txStore.transactions))

        // Local validation behavior remains intact (duplicate, forbidden '|', blank name)
        val duplicateErr = finStore.saveCategory(
            FinanceCategory("dup-1", "Ăn uống", TransactionTypeUi.EXPENSE, "food", 0),
            makeDefault = false,
            transactions = txStore.transactions
        )
        assertEquals("Danh mục cùng tên đã tồn tại.", duplicateErr)

        val pipeErr = finStore.saveCategory(
            FinanceCategory("pipe-1", "Test|Pipe", TransactionTypeUi.EXPENSE, "food", 0),
            makeDefault = false,
            transactions = txStore.transactions
        )
        assertTrue(pipeErr?.contains("|") == true)

        // Local legacy/custom category state operations remain independent of server categories
        val customLocalTx = TransactionUi(
            id = 5001L,
            title = "Chi tiêu cục bộ",
            category = "Danh mục cục bộ riêng",
            amount = 50000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "29/11/2026",
            time = "10:00",
            iconKey = "other"
        )
        val localStateWithArchivedDefault = FinanceState(
            categories = builtInCategories().map {
                if (it.id == "food") it.copy(archived = true) else it
            },
            defaultExpenseCategoryId = "food"
        )
        assertEquals("Di chuyển", localStateWithArchivedDefault.defaultExpenseName(listOf(customLocalTx)))
        assertTrue(
            localStateWithArchivedDefault.allCategories(listOf(customLocalTx))
                .any { it.name == "Danh mục cục bộ riêng" && it.id.startsWith("legacy-") }
        )
    }

    @Test
    fun createEditArchiveRestoreAndSystemCategoryProtectionWorkEndToEndWithoutTouchingLocalStores() = runBlocking {
        val (_, txStore, finStore) = setupTestLocalStores()
        val initialLocalCategories = finStore.state.categories.toList()
        val serverCategories = mutableListOf(systemExpense, userExpense)

        val api = FakeCategoryApi().apply {
            handler = { Response.success(serverCategories.toList()) }
            createHandler = { _, req ->
                val created = FinanceCategoryDto(
                    categoryId = 30L,
                    ownership = "USER",
                    systemCategory = false,
                    name = req.name,
                    type = req.type,
                    iconKey = req.iconKey,
                    colorHex = req.colorHex,
                    defaultCategory = req.defaultCategory == true,
                    active = true,
                    archived = false
                )
                serverCategories.add(created)
                Response.success(201, created)
            }
            updateHandler = { _, id, req ->
                val existing = serverCategories.first { it.categoryId == id }
                val updated = existing.copy(
                    name = req.name,
                    type = req.type,
                    iconKey = req.iconKey,
                    colorHex = req.colorHex,
                    defaultCategory = req.defaultCategory == true
                )
                val idx = serverCategories.indexOfFirst { it.categoryId == id }
                serverCategories[idx] = updated
                Response.success(200, updated)
            }
            archiveHandler = { _, id, req ->
                val existing = serverCategories.first { it.categoryId == id }
                val updated = existing.copy(
                    archived = req.archived,
                    active = !req.archived,
                    defaultCategory = if (req.archived) false else existing.defaultCategory
                )
                val idx = serverCategories.indexOfFirst { it.categoryId == id }
                serverCategories[idx] = updated
                Response.success(200, updated)
            }
        }
        val vm = RemoteFinanceCategoriesViewModel(
            repository = RemoteFinanceCategoryRepository(api) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail },
            dispatcher = Dispatchers.Unconfined
        )

        vm.checkSessionAndLoad()
        val loaded = vm.uiState.value as RemoteFinanceCategoriesUiState.Success
        assertEquals(2, loaded.categories.size)

        // System category cannot be opened for editing or archived
        val sysCat = loaded.categories.first { it.systemCategory }
        vm.openEditEditor(sysCat)
        assertNull(vm.editorDraft.value)
        assertEquals(403, (vm.mutationPhase.value as RemoteCategoryMutationPhase.Rejected).statusCode)

        vm.requestArchiveToggle(sysCat)
        assertNull(vm.pendingArchive.value)
        assertEquals(403, (vm.mutationPhase.value as RemoteCategoryMutationPhase.Rejected).statusCode)

        // Create flow with validation first
        vm.openCreateEditor(RemoteCategoryType.EXPENSE)
        assertEquals(RemoteCategoryEditorMode.CREATE, vm.editorDraft.value?.mode)
        vm.submitEditor()
        assertTrue(vm.mutationPhase.value is RemoteCategoryMutationPhase.ValidationError)
        assertEquals(0, api.createCalls)

        vm.updateDraftDefault(true)
        vm.updateDraftType(RemoteCategoryType.INCOME)
        assertFalse(vm.editorDraft.value!!.defaultCategory)
        vm.updateDraftType(RemoteCategoryType.EXPENSE)
        vm.updateDraftName("  Thể thao  ")
        vm.updateDraftIcon("fitness")
        vm.updateDraftColor("#e3f3ed")
        vm.submitEditor()

        assertEquals(1, api.createCalls)
        assertNull(vm.editorDraft.value)
        assertEquals(RemoteCategoryMutationAction.CREATE, (vm.mutationPhase.value as RemoteCategoryMutationPhase.Success).action)
        assertEquals(3, (vm.uiState.value as RemoteFinanceCategoriesUiState.Success).categories.size)

        // Edit flow
        val createdCat = (vm.uiState.value as RemoteFinanceCategoriesUiState.Success).categories.first { it.categoryId == 30L }
        vm.openEditEditor(createdCat)
        assertEquals(RemoteCategoryEditorMode.EDIT, vm.editorDraft.value?.mode)
        vm.updateDraftName("Thể thao & Gym")
        vm.updateDraftDefault(true)
        vm.submitEditor()

        assertEquals(1, api.updateCalls)
        assertNull(vm.editorDraft.value)
        assertEquals("Thể thao & Gym", (vm.uiState.value as RemoteFinanceCategoriesUiState.Success).categories.first { it.categoryId == 30L }.name)

        // Archive prompt dismiss -> 0 calls, then confirm -> archived=true, then restore -> archived=false
        val updatedCat = (vm.uiState.value as RemoteFinanceCategoriesUiState.Success).categories.first { it.categoryId == 30L }
        vm.requestArchiveToggle(updatedCat)
        assertTrue(vm.pendingArchive.value?.targetArchived == true)
        vm.dismissArchivePrompt()
        assertNull(vm.pendingArchive.value)
        assertEquals(0, api.archiveCalls)

        vm.requestArchiveToggle(updatedCat)
        vm.confirmArchiveToggle()
        assertEquals(1, api.archiveCalls)
        assertTrue((vm.uiState.value as RemoteFinanceCategoriesUiState.Success).categories.first { it.categoryId == 30L }.archived)

        val archivedCat = (vm.uiState.value as RemoteFinanceCategoriesUiState.Success).categories.first { it.categoryId == 30L }
        vm.requestArchiveToggle(archivedCat)
        assertFalse(vm.pendingArchive.value!!.targetArchived)
        vm.confirmArchiveToggle()
        assertEquals(2, api.archiveCalls)
        assertFalse((vm.uiState.value as RemoteFinanceCategoriesUiState.Success).categories.first { it.categoryId == 30L }.archived)

        // Local stores completely untouched
        assertEquals(initialLocalCategories, finStore.state.categories)
        assertEquals(0, txStore.insertCallCount)
    }

    @Test
    fun conflictNetworkAndDoubleSubmitDuringMutationAreHandledSafely() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val api = FakeCategoryApi().apply {
            handler = { Response.success(listOf(systemExpense, userExpense)) }
            createHandler = { _, _ ->
                entered.complete(Unit)
                gate.await()
                Response.error(409, """{"message":"Category 'Cà phê QA' already exists for EXPENSE"}""".toResponseBody())
            }
            updateHandler = { _, _, _ -> throw IOException("timeout") }
        }
        val vm = RemoteFinanceCategoriesViewModel(
            repository = RemoteFinanceCategoryRepository(api) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail },
            dispatcher = Dispatchers.Default
        )
        vm.checkSessionAndLoad()
        awaitState(vm) { it is RemoteFinanceCategoriesUiState.Success }

        // Double submit while POST is in flight sends only 1 network request
        vm.openCreateEditor()
        vm.updateDraftName("Cà phê QA")
        vm.submitEditor()
        entered.await()
        vm.submitEditor()
        assertEquals(1, api.createCalls)

        gate.complete(Unit)
        withTimeout(3_000L) {
            while (vm.mutationPhase.value !is RemoteCategoryMutationPhase.Rejected) delay(10L)
        }
        val rejected = vm.mutationPhase.value as RemoteCategoryMutationPhase.Rejected
        assertEquals(409, rejected.statusCode)
        assertTrue(rejected.message.contains("đã tồn tại"))
        assertNotNull(vm.editorDraft.value)

        // Network error on PUT does not auto-retry
        vm.closeEditor()
        val editable = (vm.uiState.value as RemoteFinanceCategoriesUiState.Success).categories.first { !it.systemCategory }
        vm.openEditEditor(editable)
        vm.updateDraftName("Mất mạng")
        vm.submitEditor()
        withTimeout(3_000L) {
            while (vm.mutationPhase.value !is RemoteCategoryMutationPhase.NetworkError) delay(10L)
        }
        assertEquals(1, api.updateCalls)
    }

    @Test
    fun logoutAndAccountSwitchDuringMutationDiscardResultAndClearDrafts() = runBlocking {
        // 1. Logout during POST
        val startedLogout = CompletableDeferred<Unit>()
        val gateLogout = CompletableDeferred<Unit>()
        val apiLogout = FakeCategoryApi().apply {
            handler = { Response.success(listOf(userExpense)) }
            createHandler = { _, _ ->
                startedLogout.complete(Unit)
                gateLogout.await()
                Response.success(201, userExpense.copy(categoryId = 99L))
            }
        }
        val vmLogout = RemoteFinanceCategoriesViewModel(
            repository = RemoteFinanceCategoryRepository(apiLogout) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail },
            dispatcher = Dispatchers.Default
        )
        vmLogout.checkSessionAndLoad()
        awaitState(vmLogout) { it is RemoteFinanceCategoriesUiState.Success }

        vmLogout.openCreateEditor()
        vmLogout.updateDraftName("Tạo khi logout")
        vmLogout.submitEditor()
        startedLogout.await()

        currentSession = null
        currentEmail = null
        vmLogout.clearForLogout()
        gateLogout.complete(Unit)
        delay(50L)

        assertEquals(RemoteFinanceCategoriesUiState.AuthenticationRequired, vmLogout.uiState.value)
        assertNull(vmLogout.editorDraft.value)
        assertNull(vmLogout.pendingArchive.value)
        assertEquals(RemoteCategoryMutationPhase.Idle, vmLogout.mutationPhase.value)

        // 2. Account switch during PUT
        currentSession = session101
        currentEmail = "qa.finance101@example.com"
        val startedSwitch = CompletableDeferred<Unit>()
        val gateSwitch = CompletableDeferred<Unit>()
        val apiSwitch = FakeCategoryApi().apply {
            handler = { auth ->
                if (auth == "Bearer token-101") Response.success(listOf(userExpense))
                else Response.success(listOf(systemExpense))
            }
            updateHandler = { _, _, _ ->
                startedSwitch.complete(Unit)
                gateSwitch.await()
                Response.success(200, userExpense.copy(name = "User A updated"))
            }
        }
        val vmSwitch = RemoteFinanceCategoriesViewModel(
            repository = RemoteFinanceCategoryRepository(apiSwitch) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail },
            dispatcher = Dispatchers.Default
        )
        vmSwitch.checkSessionAndLoad()
        awaitState(vmSwitch) { it is RemoteFinanceCategoriesUiState.Success }

        vmSwitch.openEditEditor(userExpense.let {
            (vmSwitch.uiState.value as RemoteFinanceCategoriesUiState.Success).categories.single()
        })
        vmSwitch.updateDraftName("User A updated")
        vmSwitch.submitEditor()
        startedSwitch.await()

        currentSession = session202
        currentEmail = "qa.finance202@example.com"
        gateSwitch.complete(Unit)
        withTimeout(3_000L) {
            while (vmSwitch.mutationPhase.value !is RemoteCategoryMutationPhase.SessionChanged) delay(10L)
        }
        assertNull(vmSwitch.editorDraft.value)
        assertEquals(RemoteFinanceCategoriesUiState.Idle, vmSwitch.uiState.value)

        vmSwitch.checkSessionAndLoad()
        val switchedSuccess = awaitState(vmSwitch) { it is RemoteFinanceCategoriesUiState.Success } as RemoteFinanceCategoriesUiState.Success
        assertEquals(listOf(10L), switchedSuccess.categories.map { it.categoryId })
    }
}
