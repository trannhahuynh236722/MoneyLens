package com.moneylens.app

import com.moneylens.app.data.BudgetMutationAction
import com.moneylens.app.data.MAX_MONTHLY_BUDGET_VND
import com.moneylens.app.data.RemoteBudgetCalculationStatus
import com.moneylens.app.data.RemoteFinanceCategoryRepository
import com.moneylens.app.data.RemoteMonthlyBudgetRepository
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.remote.finance.ArchiveCategoryDto
import com.moneylens.app.data.remote.finance.CategoryBudgetSummaryDto
import com.moneylens.app.data.remote.finance.CreateCategoryDto
import com.moneylens.app.data.remote.finance.CreateMonthlyBudgetDto
import com.moneylens.app.data.remote.finance.FinanceCategoryApi
import com.moneylens.app.data.remote.finance.FinanceCategoryDto
import com.moneylens.app.data.remote.finance.MonthlyBudgetApi
import com.moneylens.app.data.remote.finance.MonthlyBudgetDto
import com.moneylens.app.data.remote.finance.MonthlyBudgetSummaryDto
import com.moneylens.app.data.remote.finance.OverallBudgetSummaryDto
import com.moneylens.app.data.remote.finance.UpdateCategoryDto
import com.moneylens.app.data.remote.finance.UpdateMonthlyBudgetDto
import com.moneylens.app.ui.screens.finance.remote.BudgetEditorMode
import com.moneylens.app.ui.screens.finance.remote.RemoteBudgetCategoriesUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteBudgetDetailUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteBudgetMutationPhase
import com.moneylens.app.ui.screens.finance.remote.RemoteMonthlyBudgetsUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteMonthlyBudgetsViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import java.io.IOException
import java.math.BigDecimal
import java.time.YearMonth

class RemoteMonthlyBudgetsViewModelTest {

    private var currentSession: AuthSessionSnapshot? =
        AuthSessionSnapshot("jwt-101", "101", Long.MAX_VALUE, refreshToken = "ref-101", loginId = 101L)
    private var currentEmail: String? = "user101@example.com"

    private val session101Relogin =
        AuthSessionSnapshot("jwt-101-b", "101", Long.MAX_VALUE, refreshToken = "ref-101-b", loginId = 102L)
    private val session202 =
        AuthSessionSnapshot("jwt-202", "202", Long.MAX_VALUE, refreshToken = "ref-202", loginId = 202L)

    private fun expenseCat(id: Long, name: String, archived: Boolean = false) = FinanceCategoryDto(
        categoryId = id,
        name = name,
        type = "EXPENSE",
        ownership = if (id <= 10L) "SYSTEM" else "USER",
        iconKey = "food",
        colorHex = "#FFE9CF",
        systemCategory = id <= 10L,
        defaultCategory = id == 1L,
        active = !archived,
        archived = archived
    )

    private fun incomeCat(id: Long, name: String) = FinanceCategoryDto(
        categoryId = id,
        name = name,
        type = "INCOME",
        ownership = "SYSTEM",
        iconKey = "wallet",
        colorHex = "#E3F3ED",
        systemCategory = true,
        defaultCategory = false,
        active = true,
        archived = false
    )

    private fun budgetDto(
        id: Long,
        month: String,
        categoryId: Long?,
        categoryName: String? = if (categoryId == null) null else "Ăn uống",
        archived: Boolean? = if (categoryId == null) null else false,
        limit: Long,
        note: String? = null
    ) = MonthlyBudgetDto(
        budgetId = id,
        month = month,
        scope = if (categoryId == null) "OVERALL" else "CATEGORY",
        categoryId = categoryId,
        categoryName = categoryName,
        categoryType = if (categoryId == null) null else "EXPENSE",
        categorySystem = if (categoryId == null) null else true,
        categoryActive = archived?.let { !it },
        categoryArchived = archived,
        limitAmount = BigDecimal.valueOf(limit),
        note = note,
        createdAt = "2026-11-01T00:00:00Z",
        updatedAt = "2026-11-01T00:00:00Z"
    )

    private fun summaryDto(
        month: String,
        overallStatus: String = "AVAILABLE",
        totalExpense: Long? = 4_500_000L,
        overallBudget: OverallBudgetSummaryDto? = null,
        categoryBudgets: List<CategoryBudgetSummaryDto> = emptyList()
    ): MonthlyBudgetSummaryDto {
        val ym = YearMonth.parse(month)
        return MonthlyBudgetSummaryDto(
            month = month,
            periodStart = ym.atDay(1).toString(),
            periodEndExclusive = ym.plusMonths(1).atDay(1).toString(),
            overallSpendingStatus = overallStatus,
            overallSpendingMessage = if (overallStatus == "AVAILABLE") null else "Không khả dụng",
            totalExpense = if (overallStatus == "AVAILABLE") totalExpense?.let(BigDecimal::valueOf) else null,
            uncategorizedExpense = if (overallStatus == "AVAILABLE") BigDecimal.ZERO else null,
            expenseTransactionCount = 3L,
            overallBudget = overallBudget,
            categoryBudgets = categoryBudgets
        )
    }

    private fun overallSummaryDto(
        id: Long,
        month: String,
        limit: Long,
        spent: Long?,
        status: String = "AVAILABLE",
        note: String? = null
    ): OverallBudgetSummaryDto {
        val ym = month
        return if (status == "AVAILABLE" && spent != null) {
            val remaining = limit - spent
            val overspent = if (spent > limit) spent - limit else 0L
            val floorPct = (spent * 100L) / limit
            val exactPct = BigDecimal.valueOf(spent).multiply(BigDecimal(100))
                .divide(BigDecimal.valueOf(limit), 2, java.math.RoundingMode.HALF_UP)
            OverallBudgetSummaryDto(
                budgetId = id,
                month = ym,
                limitAmount = BigDecimal.valueOf(limit),
                note = note,
                spentAmount = BigDecimal.valueOf(spent),
                remainingAmount = BigDecimal.valueOf(remaining),
                overspentAmount = BigDecimal.valueOf(overspent),
                usagePercent = BigDecimal.valueOf(floorPct),
                exactUsagePercent = exactPct,
                nearLimit = spent * 10L >= limit * 8L,
                overspent = spent > limit,
                calculationStatus = "AVAILABLE",
                calculationMessage = null
            )
        } else {
            OverallBudgetSummaryDto(
                budgetId = id,
                month = ym,
                limitAmount = BigDecimal.valueOf(limit),
                note = note,
                spentAmount = null,
                remainingAmount = null,
                overspentAmount = null,
                usagePercent = null,
                exactUsagePercent = null,
                nearLimit = false,
                overspent = false,
                calculationStatus = status,
                calculationMessage = "Không thể tính vì dữ liệu $status"
            )
        }
    }

    private fun catSummaryDto(
        id: Long,
        month: String,
        categoryId: Long,
        categoryName: String,
        limit: Long,
        spent: Long?,
        status: String = "AVAILABLE",
        archived: Boolean = false,
        note: String? = null
    ): CategoryBudgetSummaryDto {
        return if (status == "AVAILABLE" && spent != null) {
            val remaining = limit - spent
            val overspent = if (spent > limit) spent - limit else 0L
            val floorPct = (spent * 100L) / limit
            val exactPct = BigDecimal.valueOf(spent).multiply(BigDecimal(100))
                .divide(BigDecimal.valueOf(limit), 2, java.math.RoundingMode.HALF_UP)
            CategoryBudgetSummaryDto(
                budgetId = id,
                month = month,
                categoryId = categoryId,
                categoryName = categoryName,
                categoryType = "EXPENSE",
                categorySystem = true,
                categoryActive = !archived,
                categoryArchived = archived,
                limitAmount = BigDecimal.valueOf(limit),
                note = note,
                spentAmount = BigDecimal.valueOf(spent),
                remainingAmount = BigDecimal.valueOf(remaining),
                overspentAmount = BigDecimal.valueOf(overspent),
                usagePercent = BigDecimal.valueOf(floorPct),
                exactUsagePercent = exactPct,
                nearLimit = spent * 10L >= limit * 8L,
                overspent = spent > limit,
                expenseTransactionCount = 2L,
                calculationStatus = "AVAILABLE",
                calculationMessage = null
            )
        } else {
            CategoryBudgetSummaryDto(
                budgetId = id,
                month = month,
                categoryId = categoryId,
                categoryName = categoryName,
                categoryType = "EXPENSE",
                categorySystem = true,
                categoryActive = !archived,
                categoryArchived = archived,
                limitAmount = BigDecimal.valueOf(limit),
                note = note,
                spentAmount = null,
                remainingAmount = null,
                overspentAmount = null,
                usagePercent = null,
                exactUsagePercent = null,
                nearLimit = false,
                overspent = false,
                expenseTransactionCount = 2L,
                calculationStatus = status,
                calculationMessage = "Không thể tính vì $status"
            )
        }
    }

    private class FakeBudgetApi : MonthlyBudgetApi {
        var listCalls = 0
        var detailCalls = 0
        var summaryCalls = 0
        var postCalls = 0
        var putCalls = 0
        var deleteCalls = 0
        val postedDtos = mutableListOf<CreateMonthlyBudgetDto>()
        val updatedDtos = mutableListOf<Pair<Long, UpdateMonthlyBudgetDto>>()

        var listHandler: suspend (String, String?) -> Response<List<MonthlyBudgetDto>> = { _, _ ->
            Response.success(emptyList())
        }
        var detailHandler: suspend (String, Long) -> Response<MonthlyBudgetDto> = { _, id ->
            Response.success(MonthlyBudgetDto(budgetId = id, month = "2026-11", scope = "OVERALL", limitAmount = BigDecimal("1000000")))
        }
        var summaryHandler: suspend (String, String) -> Response<MonthlyBudgetSummaryDto> = { _, m ->
            val ym = YearMonth.parse(m)
            Response.success(
                MonthlyBudgetSummaryDto(
                    month = m,
                    periodStart = ym.atDay(1).toString(),
                    periodEndExclusive = ym.plusMonths(1).atDay(1).toString(),
                    overallSpendingStatus = "AVAILABLE",
                    totalExpense = BigDecimal.ZERO,
                    uncategorizedExpense = BigDecimal.ZERO,
                    expenseTransactionCount = 0L,
                    overallBudget = null,
                    categoryBudgets = emptyList()
                )
            )
        }
        var postHandler: suspend (String, CreateMonthlyBudgetDto) -> Response<MonthlyBudgetDto> = { _, _ ->
            Response.error(500, "unconfigured".toResponseBody())
        }
        var putHandler: suspend (String, Long, UpdateMonthlyBudgetDto) -> Response<MonthlyBudgetDto> = { _, _, _ ->
            Response.error(500, "unconfigured".toResponseBody())
        }
        var deleteHandler: suspend (String, Long) -> Response<Unit> = { _, _ ->
            Response.success(204, Unit)
        }

        override suspend fun getBudgets(authorization: String, month: String?): Response<List<MonthlyBudgetDto>> {
            listCalls++
            return listHandler(authorization, month)
        }

        override suspend fun getBudget(authorization: String, budgetId: Long): Response<MonthlyBudgetDto> {
            detailCalls++
            return detailHandler(authorization, budgetId)
        }

        override suspend fun getBudgetSummary(authorization: String, month: String): Response<MonthlyBudgetSummaryDto> {
            summaryCalls++
            return summaryHandler(authorization, month)
        }

        override suspend fun createBudget(
            authorization: String,
            request: CreateMonthlyBudgetDto
        ): Response<MonthlyBudgetDto> {
            postCalls++
            postedDtos.add(request)
            return postHandler(authorization, request)
        }

        override suspend fun updateBudget(
            authorization: String,
            budgetId: Long,
            request: UpdateMonthlyBudgetDto
        ): Response<MonthlyBudgetDto> {
            putCalls++
            updatedDtos.add(budgetId to request)
            return putHandler(authorization, budgetId, request)
        }

        override suspend fun deleteBudget(authorization: String, budgetId: Long): Response<Unit> {
            deleteCalls++
            return deleteHandler(authorization, budgetId)
        }
    }

    private class FakeCategoryApi(
        var categories: List<FinanceCategoryDto> = emptyList()
    ) : FinanceCategoryApi {
        var calls = 0
        override suspend fun getCategories(
            authorization: String,
            type: String?,
            includeArchived: Boolean?
        ): Response<List<FinanceCategoryDto>> {
            calls++
            return Response.success(categories)
        }

        override suspend fun createCategory(
            authorization: String,
            request: CreateCategoryDto
        ): Response<FinanceCategoryDto> = throw UnsupportedOperationException()

        override suspend fun updateCategory(
            authorization: String,
            categoryId: Long,
            request: UpdateCategoryDto
        ): Response<FinanceCategoryDto> = throw UnsupportedOperationException()

        override suspend fun archiveCategory(
            authorization: String,
            categoryId: Long,
            request: ArchiveCategoryDto
        ): Response<FinanceCategoryDto> = throw UnsupportedOperationException()
    }

    private fun createVm(
        budgetApi: FakeBudgetApi,
        categoryApi: FakeCategoryApi = FakeCategoryApi(
            listOf(
                expenseCat(12L, "Ăn uống"),
                expenseCat(15L, "Đi lại"),
                expenseCat(99L, "Lưu trữ cũ", archived = true),
                incomeCat(50L, "Lương")
            )
        ),
        initialMonth: YearMonth = YearMonth.of(2026, 11)
    ): RemoteMonthlyBudgetsViewModel {
        return RemoteMonthlyBudgetsViewModel(
            budgetRepository = RemoteMonthlyBudgetRepository(budgetApi) { currentSession },
            categoryRepository = RemoteFinanceCategoryRepository(categoryApi) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail },
            initialMonthProvider = { initialMonth },
            dispatcher = Dispatchers.Unconfined
        )
    }

    @Test
    fun loadAndMonthNavigationAcrossYearBoundaries_preservesWarningsAndScopeSeparation() = runBlocking {
        val budgetApi = FakeBudgetApi()
        budgetApi.listHandler = { _, month ->
            if (month == "2026-01") {
                Response.success(
                    listOf(
                        budgetDto(1L, "2026-01", null, limit = 10_000_000L, note = "Tổng T1"),
                        budgetDto(2L, "2026-01", 12L, "Ăn uống", limit = 6_000_000L)
                    )
                )
            } else {
                Response.success(emptyList())
            }
        }
        budgetApi.summaryHandler = { _, month ->
            if (month == "2026-01") {
                Response.success(
                    summaryDto(
                        month = "2026-01",
                        totalExpense = 8_500_000L,
                        overallBudget = overallSummaryDto(1L, "2026-01", 10_000_000L, 8_500_000L, note = "Tổng T1"),
                        categoryBudgets = listOf(
                            catSummaryDto(2L, "2026-01", 12L, "Ăn uống", 6_000_000L, 7_200_000L)
                        )
                    )
                )
            } else {
                Response.success(summaryDto(month = month, totalExpense = 0L))
            }
        }

        val vm = createVm(budgetApi, initialMonth = YearMonth.of(2026, 1))
        vm.checkSessionAndLoad()

        val jan = vm.uiState.value as RemoteMonthlyBudgetsUiState.Loaded
        assertEquals(YearMonth.of(2026, 1), jan.month)
        assertTrue(jan.summary!!.overallBudget!!.nearLimit)
        assertFalse(jan.summary!!.overallBudget!!.overspent)
        // Category budget limit (6M) is never added to overall budget (10M)
        assertEquals(10_000_000L, jan.summary!!.overallBudget!!.limitAmount)
        assertTrue(jan.summary!!.categoryBudgets.single().overspent)
        assertEquals(1_200_000L, jan.summary!!.categoryBudgets.single().overspentAmount)

        // Cross year boundary back: 2026-01 -> 2025-12
        vm.previousMonth()
        val dec = vm.uiState.value as RemoteMonthlyBudgetsUiState.Loaded
        assertEquals(YearMonth.of(2025, 12), dec.month)
        assertTrue(dec.isEmptyMonth)

        // Cross year boundary forward: 2025-12 -> 2026-01
        vm.nextMonth()
        val janAgain = vm.uiState.value as RemoteMonthlyBudgetsUiState.Loaded
        assertEquals(YearMonth.of(2026, 1), janAgain.month)
    }

    @Test
    fun createOverallAndCategoryBudgets_requireConfirmation_useServerCategoryId_andNeverTouchLocalStores() = runBlocking {
        val (_, txStore, financeStore) = setupTestLocalStores()
        val initialLocalBudgets = financeStore.state.budgets
        val initialLocalTxs = txStore.transactions

        val serverBudgets = mutableListOf<MonthlyBudgetDto>()
        val budgetApi = FakeBudgetApi()
        budgetApi.listHandler = { _, _ -> Response.success(serverBudgets.toList()) }
        budgetApi.summaryHandler = { _, m ->
            val overall = serverBudgets.firstOrNull { it.categoryId == null }?.let {
                overallSummaryDto(it.budgetId!!, m!!, it.limitAmount!!.toLong(), 1_000_000L, note = it.note)
            }
            val cats = serverBudgets.filter { it.categoryId != null }.map {
                catSummaryDto(it.budgetId!!, m!!, it.categoryId!!, it.categoryName!!, it.limitAmount!!.toLong(), 250_000L, note = it.note)
            }
            Response.success(summaryDto(m!!, totalExpense = 1_000_000L, overallBudget = overall, categoryBudgets = cats))
        }
        budgetApi.postHandler = { _, req ->
            val created = budgetDto(
                id = if (req.categoryId == null) 501L else 502L,
                month = req.month,
                categoryId = req.categoryId,
                categoryName = if (req.categoryId == 15L) "Đi lại" else null,
                limit = req.limitAmount,
                note = req.note
            )
            serverBudgets.add(created)
            Response.success(201, created)
        }

        val vm = createVm(budgetApi)
        vm.checkSessionAndLoad()

        // Only active EXPENSE categories are selectable (INCOME #50 & archived #99 excluded)
        val eligible = vm.eligibleExpenseCategoriesForCreate()
        assertEquals(listOf(12L, 15L), eligible.map { it.categoryId })

        // Create Overall budget
        vm.openCreateOverallEditor()
        assertEquals(BudgetEditorMode.CREATE_OVERALL, vm.editorDraft.value?.mode)
        vm.updateEditorLimitInput("10000000")
        vm.updateEditorNoteInput("Tổng tháng 11")
        vm.requestSaveConfirmation()
        assertEquals(0, budgetApi.postCalls)
        assertTrue(vm.mutationPhase.value is RemoteBudgetMutationPhase.ConfirmationPending)
        vm.confirmPendingMutation()
        assertEquals(1, budgetApi.postCalls)
        assertNull(budgetApi.postedDtos[0].categoryId)
        assertTrue(vm.mutationPhase.value is RemoteBudgetMutationPhase.Success)

        // Create Category budget using real server categoryId 15L
        vm.openCreateCategoryEditor()
        vm.selectEditorCategory(15L)
        vm.updateEditorLimitInput("2500000")
        vm.requestSaveConfirmation()
        assertEquals(1, budgetApi.postCalls)
        vm.confirmPendingMutation()
        assertEquals(2, budgetApi.postCalls)
        assertEquals(15L, budgetApi.postedDtos[1].categoryId)

        // Category #15 is now excluded from create eligibility for same month
        assertEquals(listOf(12L), vm.eligibleExpenseCategoriesForCreate().map { it.categoryId })

        // Zero FinanceStore or TransactionStore mutation
        assertEquals(initialLocalBudgets, financeStore.state.budgets)
        assertEquals(0, financeStore.assignTransactionCallCount)
        assertEquals(initialLocalTxs, txStore.transactions)
        assertEquals(0, txStore.insertCallCount)
        assertEquals(0, txStore.saveCallCount)
        assertEquals(0, txStore.deleteCallCount)
    }

    @Test
    fun editLimitAndNote_andDeleteWithExplicitConfirmation_andDetailDialog() = runBlocking {
        val currentList = mutableListOf(
            budgetDto(70L, "2026-11", 12L, "Ăn uống", limit = 3_000_000L, note = "Cũ")
        )
        val budgetApi = FakeBudgetApi()
        budgetApi.listHandler = { _, _ -> Response.success(currentList.toList()) }
        budgetApi.detailHandler = { _, _ -> Response.success(currentList.single()) }
        budgetApi.summaryHandler = { _, m ->
            Response.success(
                summaryDto(
                    month = m!!,
                    categoryBudgets = currentList.map {
                        catSummaryDto(it.budgetId!!, m, it.categoryId!!, it.categoryName!!, it.limitAmount!!.toLong(), 500_000L, note = it.note)
                    }
                )
            )
        }
        budgetApi.putHandler = { _, id, req ->
            val updated = budgetDto(id, "2026-11", 12L, "Ăn uống", limit = req.limitAmount, note = req.note)
            currentList[0] = updated
            Response.success(updated)
        }
        budgetApi.deleteHandler = { _, _ ->
            currentList.clear()
            Response.success(204, Unit)
        }

        val vm = createVm(budgetApi)
        vm.checkSessionAndLoad()

        // Detail check
        vm.loadBudgetDetail(70L)
        assertTrue(vm.detailState.value is RemoteBudgetDetailUiState.Loaded)

        // Edit limit & note
        val catSummary = (vm.uiState.value as RemoteMonthlyBudgetsUiState.Loaded).summary!!.categoryBudgets.single()
        vm.openEditCategory(catSummary)
        vm.updateEditorLimitInput(MAX_MONTHLY_BUDGET_VND.toString())
        vm.updateEditorNoteInput("Mới")
        vm.requestSaveConfirmation()
        assertEquals(0, budgetApi.putCalls)
        vm.confirmPendingMutation()
        assertEquals(1, budgetApi.putCalls)
        assertEquals(MAX_MONTHLY_BUDGET_VND, budgetApi.updatedDtos[0].second.limitAmount)
        assertEquals("Mới", budgetApi.updatedDtos[0].second.note)

        // Dismiss delete confirmation -> zero DELETE call
        vm.requestDeleteConfirmation(70L, "Ăn uống (2026-11)")
        vm.dismissConfirmation()
        assertEquals(0, budgetApi.deleteCalls)

        // Confirm delete -> DELETE 204 and reloads empty month
        vm.requestDeleteConfirmation(70L, "Ăn uống (2026-11)")
        vm.confirmPendingMutation()
        assertEquals(1, budgetApi.deleteCalls)
        val afterDelete = vm.uiState.value as RemoteMonthlyBudgetsUiState.Loaded
        assertTrue(afterDelete.isEmptyMonth)
    }

    @Test
    fun validationRules_rejectFractionalZeroOverflowAndTooLongNotesWithoutCallingApi() = runBlocking {
        val budgetApi = FakeBudgetApi()
        val vm = createVm(budgetApi)
        vm.checkSessionAndLoad()

        vm.openCreateOverallEditor()

        vm.updateEditorLimitInput("1000.50")
        vm.requestSaveConfirmation()
        assertTrue(vm.mutationPhase.value is RemoteBudgetMutationPhase.ValidationError)

        vm.updateEditorLimitInput("0")
        vm.requestSaveConfirmation()
        assertTrue(vm.mutationPhase.value is RemoteBudgetMutationPhase.ValidationError)

        vm.updateEditorLimitInput("1000000000000000")
        vm.requestSaveConfirmation()
        assertTrue(vm.mutationPhase.value is RemoteBudgetMutationPhase.ValidationError)

        vm.updateEditorLimitInput("500000")
        vm.updateEditorNoteInput("a".repeat(501))
        vm.requestSaveConfirmation()
        assertTrue(vm.mutationPhase.value is RemoteBudgetMutationPhase.ValidationError)

        assertEquals(0, budgetApi.postCalls)
    }

    @Test
    fun monthChangeWhileInFlight_discardsStaleResponse() = runBlocking {
        val novGate = CompletableDeferred<Unit>()
        val novEntered = CompletableDeferred<Unit>()
        val budgetApi = FakeBudgetApi()
        budgetApi.listHandler = { _, month ->
            if (month == "2026-11") {
                novEntered.complete(Unit)
                novGate.await()
                Response.success(listOf(budgetDto(1L, "2026-11", null, limit = 9_000_000L)))
            } else {
                Response.success(listOf(budgetDto(2L, "2026-10", null, limit = 4_000_000L)))
            }
        }
        budgetApi.summaryHandler = { _, month ->
            Response.success(
                summaryDto(
                    month = month!!,
                    overallBudget = if (month == "2026-10") overallSummaryDto(2L, "2026-10", 4_000_000L, 1_000_000L)
                    else overallSummaryDto(1L, "2026-11", 9_000_000L, 2_000_000L)
                )
            )
        }

        // Use Unconfined only for fast switch? Need IO/Default or manual CompletableDeferred!
        val asyncVm = RemoteMonthlyBudgetsViewModel(
            budgetRepository = RemoteMonthlyBudgetRepository(budgetApi) { currentSession },
            categoryRepository = RemoteFinanceCategoryRepository(FakeCategoryApi()) { currentSession },
            sessionProvider = { currentSession },
            userEmailProvider = { currentEmail },
            initialMonthProvider = { YearMonth.of(2026, 11) },
            dispatcher = Dispatchers.Default
        )
        asyncVm.checkSessionAndLoad()
        novEntered.await()

        asyncVm.selectMonth(YearMonth.of(2026, 10))
        // Wait until October finishes loading
        val deadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadline) {
            val s = asyncVm.uiState.value
            if (s is RemoteMonthlyBudgetsUiState.Loaded && s.month == YearMonth.of(2026, 10)) break
            kotlinx.coroutines.delay(10L)
        }
        novGate.complete(Unit)
        kotlinx.coroutines.delay(50L)

        val finalState = asyncVm.uiState.value as RemoteMonthlyBudgetsUiState.Loaded
        assertEquals(YearMonth.of(2026, 10), finalState.month)
        assertEquals(4_000_000L, finalState.summary?.overallBudget?.limitAmount)
    }

    @Test
    fun sameUserRelogin_logoutDuringGetAndPost_andAccountSwitchDuringPut_clearStaleState() = runBlocking {
        // 1. Same-user re-login clears previous login's loaded budgets
        val budgetApi = FakeBudgetApi()
        budgetApi.listHandler = { _, _ ->
            val id = if (currentSession?.loginId == 101L) 1L else 2L
            Response.success(listOf(budgetDto(id, "2026-11", null, limit = id * 1_000_000L)))
        }
        budgetApi.summaryHandler = { _, m ->
            val id = if (currentSession?.loginId == 101L) 1L else 2L
            Response.success(summaryDto(m!!, overallBudget = overallSummaryDto(id, m, id * 1_000_000L, 100_000L)))
        }
        val vm = createVm(budgetApi)
        vm.checkSessionAndLoad()
        assertEquals(1L, (vm.uiState.value as RemoteMonthlyBudgetsUiState.Loaded).budgets.single().budgetId)

        currentSession = session101Relogin
        vm.checkSessionAndLoad()
        assertEquals(2L, (vm.uiState.value as RemoteMonthlyBudgetsUiState.Loaded).budgets.single().budgetId)

        // 2. Logout during GET
        val getGate = CompletableDeferred<Unit>()
        val getEntered = CompletableDeferred<Unit>()
        val apiLogoutGet = FakeBudgetApi().apply {
            listHandler = { _, _ ->
                getEntered.complete(Unit)
                getGate.await()
                Response.success(listOf(budgetDto(9L, "2026-11", null, limit = 1_000_000L)))
            }
        }
        val vmLogoutGet = RemoteMonthlyBudgetsViewModel(
            budgetRepository = RemoteMonthlyBudgetRepository(apiLogoutGet) { currentSession },
            categoryRepository = RemoteFinanceCategoryRepository(FakeCategoryApi()) { currentSession },
            sessionProvider = { currentSession },
            initialMonthProvider = { YearMonth.of(2026, 11) },
            dispatcher = Dispatchers.Default
        )
        vmLogoutGet.checkSessionAndLoad()
        getEntered.await()
        currentSession = null
        getGate.complete(Unit)
        val t1 = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < t1 &&
            vmLogoutGet.uiState.value !is RemoteMonthlyBudgetsUiState.AuthenticationRequired
        ) {
            kotlinx.coroutines.delay(10L)
        }
        assertEquals(RemoteMonthlyBudgetsUiState.AuthenticationRequired, vmLogoutGet.uiState.value)

        // 3. Logout during POST
        currentSession = session101Relogin
        val postGate = CompletableDeferred<Unit>()
        val postEntered = CompletableDeferred<Unit>()
        val apiLogoutPost = FakeBudgetApi().apply {
            postHandler = { _, _ ->
                postEntered.complete(Unit)
                postGate.await()
                Response.success(201, budgetDto(88L, "2026-11", null, limit = 500_000L))
            }
        }
        val vmLogoutPost = RemoteMonthlyBudgetsViewModel(
            budgetRepository = RemoteMonthlyBudgetRepository(apiLogoutPost) { currentSession },
            categoryRepository = RemoteFinanceCategoryRepository(FakeCategoryApi()) { currentSession },
            sessionProvider = { currentSession },
            initialMonthProvider = { YearMonth.of(2026, 11) },
            dispatcher = Dispatchers.Default
        )
        vmLogoutPost.checkSessionAndLoad()
        vmLogoutPost.openCreateOverallEditor()
        vmLogoutPost.updateEditorLimitInput("500000")
        vmLogoutPost.requestSaveConfirmation()
        vmLogoutPost.confirmPendingMutation()
        postEntered.await()
        currentSession = null
        postGate.complete(Unit)
        val t2 = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < t2 &&
            vmLogoutPost.uiState.value !is RemoteMonthlyBudgetsUiState.AuthenticationRequired
        ) {
            kotlinx.coroutines.delay(10L)
        }
        assertEquals(RemoteMonthlyBudgetsUiState.AuthenticationRequired, vmLogoutPost.uiState.value)
        assertEquals(RemoteBudgetMutationPhase.Idle, vmLogoutPost.mutationPhase.value)

        // 4. Account switch during PUT
        currentSession = session101Relogin
        val putGate = CompletableDeferred<Unit>()
        val putEntered = CompletableDeferred<Unit>()
        val apiSwitchPut = FakeBudgetApi().apply {
            listHandler = { _, _ -> Response.success(listOf(budgetDto(44L, "2026-11", null, limit = 2_000_000L))) }
            summaryHandler = { _, m ->
                Response.success(summaryDto(m!!, overallBudget = overallSummaryDto(44L, m, 2_000_000L, 100_000L)))
            }
            putHandler = { _, id, req ->
                putEntered.complete(Unit)
                putGate.await()
                Response.success(budgetDto(id, "2026-11", null, limit = req.limitAmount))
            }
        }
        val vmSwitchPut = RemoteMonthlyBudgetsViewModel(
            budgetRepository = RemoteMonthlyBudgetRepository(apiSwitchPut) { currentSession },
            categoryRepository = RemoteFinanceCategoryRepository(FakeCategoryApi()) { currentSession },
            sessionProvider = { currentSession },
            initialMonthProvider = { YearMonth.of(2026, 11) },
            dispatcher = Dispatchers.Default
        )
        vmSwitchPut.checkSessionAndLoad()
        val deadlineLoad = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadlineLoad && vmSwitchPut.uiState.value !is RemoteMonthlyBudgetsUiState.Loaded) {
            kotlinx.coroutines.delay(10L)
        }
        val overall = (vmSwitchPut.uiState.value as RemoteMonthlyBudgetsUiState.Loaded).summary!!.overallBudget!!
        vmSwitchPut.openEditOverall(overall)
        vmSwitchPut.updateEditorLimitInput("3000000")
        vmSwitchPut.requestSaveConfirmation()
        vmSwitchPut.confirmPendingMutation()
        putEntered.await()
        currentSession = session202
        putGate.complete(Unit)
        val t3 = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < t3 &&
            vmSwitchPut.uiState.value !is RemoteMonthlyBudgetsUiState.SessionChanged
        ) {
            kotlinx.coroutines.delay(10L)
        }
        assertEquals(RemoteMonthlyBudgetsUiState.SessionChanged, vmSwitchPut.uiState.value)
        assertTrue(vmSwitchPut.mutationPhase.value is RemoteBudgetMutationPhase.SessionChanged)
    }

    @Test
    fun timeoutAfterPostAndDelete_noAutoRetry_doubleSubmitBlocked_andReadOnlyReconciliation() = runBlocking {
        val postGate = CompletableDeferred<Unit>()
        val postEntered = CompletableDeferred<Unit>()
        val budgetApi = FakeBudgetApi().apply {
            postHandler = { _, _ ->
                postEntered.complete(Unit)
                postGate.await()
                throw IOException("timeout")
            }
            deleteHandler = { _, _ ->
                throw IOException("timeout")
            }
        }
        val vm = RemoteMonthlyBudgetsViewModel(
            budgetRepository = RemoteMonthlyBudgetRepository(budgetApi) { currentSession },
            categoryRepository = RemoteFinanceCategoryRepository(FakeCategoryApi()) { currentSession },
            sessionProvider = { currentSession },
            initialMonthProvider = { YearMonth.of(2026, 11) },
            dispatcher = Dispatchers.Default
        )
        vm.checkSessionAndLoad()
        val d1 = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < d1 && vm.uiState.value !is RemoteMonthlyBudgetsUiState.Loaded) {
            kotlinx.coroutines.delay(10L)
        }

        // Start POST and attempt immediate duplicate submit while in-flight
        vm.openCreateOverallEditor()
        vm.updateEditorLimitInput("7000000")
        vm.requestSaveConfirmation()
        vm.confirmPendingMutation()
        postEntered.await()
        vm.confirmPendingMutation()
        assertEquals(1, budgetApi.postCalls)

        postGate.complete(Unit)
        val d2 = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < d2 && vm.mutationPhase.value !is RemoteBudgetMutationPhase.UncertainCreate) {
            kotlinx.coroutines.delay(10L)
        }
        assertTrue(vm.mutationPhase.value is RemoteBudgetMutationPhase.UncertainCreate)
        assertEquals(1, budgetApi.postCalls)

        // Read-only reconciliation finds server budget ID 901 with exact submitted values
        budgetApi.listHandler = { _, _ ->
            Response.success(listOf(budgetDto(901L, "2026-11", null, limit = 7_000_000L)))
        }
        budgetApi.summaryHandler = { _, m ->
            Response.success(summaryDto(m!!, overallBudget = overallSummaryDto(901L, m, 7_000_000L, 0L)))
        }
        vm.reconcileUncertainCreate()
        val d3 = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < d3 && vm.mutationPhase.value !is RemoteBudgetMutationPhase.ReconciledCreateFound) {
            kotlinx.coroutines.delay(10L)
        }
        val reconciled = vm.mutationPhase.value as RemoteBudgetMutationPhase.ReconciledCreateFound
        assertEquals(901L, reconciled.budget.budgetId)
        assertTrue(reconciled.matchesSubmittedValues)
        assertEquals(1, budgetApi.postCalls)

        // Timeout after DELETE -> no auto retry, enters UncertainModifyOrDelete, refresh reloads
        vm.clearMutationFeedback()
        vm.requestDeleteConfirmation(901L, "Ngân sách tổng")
        vm.confirmPendingMutation()
        val d4 = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < d4 && vm.mutationPhase.value !is RemoteBudgetMutationPhase.UncertainModifyOrDelete) {
            kotlinx.coroutines.delay(10L)
        }
        val uncertainDel = vm.mutationPhase.value as RemoteBudgetMutationPhase.UncertainModifyOrDelete
        assertEquals(BudgetMutationAction.DELETE, uncertainDel.action)
        assertEquals(1, budgetApi.deleteCalls)

        budgetApi.listHandler = { _, _ -> Response.success(emptyList()) }
        budgetApi.summaryHandler = { _, m -> Response.success(summaryDto(m, overallBudget = null)) }
        vm.refreshAfterUncertainMutation()
        val d5 = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < d5) {
            val s = vm.uiState.value
            if (s is RemoteMonthlyBudgetsUiState.Loaded && s.isEmptyMonth) break
            kotlinx.coroutines.delay(10L)
        }
        assertEquals(1, budgetApi.deleteCalls)
        assertTrue((vm.uiState.value as RemoteMonthlyBudgetsUiState.Loaded).isEmptyMonth)
    }

    @Test
    fun noMutationOnRepeatedLoadsOrDraftEdits_andSummaryUnavailablePreservesBudgetsWithoutZero() = runBlocking {
        val budgetApi = FakeBudgetApi()
        budgetApi.listHandler = { _, _ ->
            Response.success(listOf(budgetDto(10L, "2026-11", null, limit = 5_000_000L)))
        }
        budgetApi.summaryHandler = { _, m ->
            Response.success(
                summaryDto(
                    month = m!!,
                    overallStatus = "UNAVAILABLE_FRACTIONAL_AMOUNT",
                    totalExpense = null,
                    overallBudget = overallSummaryDto(10L, m, 5_000_000L, null, status = "UNAVAILABLE_FRACTIONAL_AMOUNT")
                )
            )
        }

        val vm = createVm(budgetApi)
        // Simulate repeated recomposition / LaunchedEffect read triggers
        repeat(5) { vm.checkSessionAndLoad() }
        vm.openCreateCategoryEditor()
        vm.updateEditorLimitInput("200000")
        vm.requestSaveConfirmation()
        vm.dismissConfirmation()
        vm.closeEditor()

        assertEquals(0, budgetApi.postCalls)
        assertEquals(0, budgetApi.putCalls)
        assertEquals(0, budgetApi.deleteCalls)

        val state = vm.uiState.value as RemoteMonthlyBudgetsUiState.Loaded
        assertEquals(RemoteBudgetCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT, state.summary!!.overallSpendingStatus)
        assertNull(state.summary!!.totalExpense)
        assertNull(state.summary!!.overallBudget!!.spentAmount)
        assertNull(state.summary!!.overallBudget!!.remainingAmount)
        assertNull(state.summary!!.overallBudget!!.usagePercent)
        assertTrue(vm.categoriesState.value is RemoteBudgetCategoriesUiState.Loaded)
    }

    @Test
    fun duplicate409_overflowStatus_summaryUnavailable_andReconcileEdgeCases() = runBlocking {
        val budgetApi = FakeBudgetApi()
        budgetApi.listHandler = { _, _ ->
            Response.success(listOf(budgetDto(11L, "2026-11", 12L, "Ăn uống", limit = 4_000_000L)))
        }
        // First load: summary endpoint returns 503 -> SummaryUnavailable keeps budgets without inventing 0đ
        budgetApi.summaryHandler = { _, _ ->
            Response.error(503, """{"message":"Service Unavailable"}""".toResponseBody())
        }

        val vm = createVm(budgetApi)
        vm.checkSessionAndLoad()

        val unavailableState = vm.uiState.value as RemoteMonthlyBudgetsUiState.Loaded
        assertNull(unavailableState.summary)
        assertNotNull(unavailableState.summaryUnavailableReason)
        assertEquals(1, unavailableState.budgets.size)

        // Second load: summary succeeds with UNAVAILABLE_OVERFLOW
        budgetApi.summaryHandler = { _, m ->
            Response.success(
                summaryDto(
                    month = m,
                    overallStatus = "UNAVAILABLE_OVERFLOW",
                    totalExpense = null,
                    categoryBudgets = listOf(
                        catSummaryDto(11L, m, 12L, "Ăn uống", 4_000_000L, null, status = "UNAVAILABLE_OVERFLOW")
                    )
                )
            )
        }
        vm.refresh()
        val overflowState = vm.uiState.value as RemoteMonthlyBudgetsUiState.Loaded
        assertEquals(RemoteBudgetCalculationStatus.UNAVAILABLE_OVERFLOW, overflowState.summary!!.overallSpendingStatus)
        assertNull(overflowState.summary!!.totalExpense)
        assertNull(overflowState.summary!!.categoryBudgets.single().spentAmount)

        // Attempting to select INCOME (#50) or archived (#99) in category editor is ignored
        vm.openCreateCategoryEditor()
        val initialSelected = vm.editorDraft.value?.categoryId
        assertEquals(15L, initialSelected)
        vm.selectEditorCategory(50L)
        assertEquals(15L, vm.editorDraft.value?.categoryId)
        vm.selectEditorCategory(99L)
        assertEquals(15L, vm.editorDraft.value?.categoryId)

        // Server 409 Conflict -> Rejected(409) without retry
        budgetApi.postHandler = { _, _ ->
            Response.error(409, """{"message":"Ngân sách tháng đã tồn tại"}""".toResponseBody())
        }
        vm.updateEditorLimitInput("1500000")
        vm.requestSaveConfirmation()
        vm.confirmPendingMutation()
        val rejected = vm.mutationPhase.value as RemoteBudgetMutationPhase.Rejected
        assertEquals(409, rejected.statusCode)
        assertEquals(1, budgetApi.postCalls)

        // Uncertain create -> reconcile finds mismatched values -> ReconciledCreateFound(matchesSubmittedValues = false)
        vm.clearMutationFeedback()
        budgetApi.postHandler = { _, _ -> throw IOException("timeout") }
        vm.updateEditorLimitInput("1500000")
        vm.requestSaveConfirmation()
        vm.confirmPendingMutation()
        assertTrue(vm.mutationPhase.value is RemoteBudgetMutationPhase.UncertainCreate)

        budgetApi.listHandler = { _, _ ->
            Response.success(
                listOf(
                    budgetDto(11L, "2026-11", 12L, "Ăn uống", limit = 4_000_000L),
                    budgetDto(77L, "2026-11", 15L, "Đi lại", limit = 2_000_000L)
                )
            )
        }
        budgetApi.summaryHandler = { _, m ->
            Response.success(
                summaryDto(
                    month = m,
                    categoryBudgets = listOf(
                        catSummaryDto(11L, m, 12L, "Ăn uống", 4_000_000L, 0L),
                        catSummaryDto(77L, m, 15L, "Đi lại", 2_000_000L, 0L)
                    )
                )
            )
        }
        vm.reconcileUncertainCreate()
        val foundMismatch = vm.mutationPhase.value as RemoteBudgetMutationPhase.ReconciledCreateFound
        assertEquals(77L, foundMismatch.budget.budgetId)
        assertFalse(foundMismatch.matchesSubmittedValues)

        // Uncertain create -> reconcile when absent -> ReconciledCreateNotFound
        vm.clearMutationFeedback()
        vm.openCreateOverallEditor()
        vm.updateEditorLimitInput("8000000")
        vm.requestSaveConfirmation()
        vm.confirmPendingMutation()
        assertTrue(vm.mutationPhase.value is RemoteBudgetMutationPhase.UncertainCreate)
        vm.reconcileUncertainCreate()
        assertTrue(vm.mutationPhase.value is RemoteBudgetMutationPhase.ReconciledCreateNotFound)
        assertEquals(3, budgetApi.postCalls)
    }

    @Test
    fun categoryGlobalMutationEvent_invalidatesCachedCategoriesForBudgetPicker() = runBlocking {
        val categoryApi = FakeCategoryApi(listOf(expenseCat(12L, "Ăn uống")))
        val budgetApi = FakeBudgetApi()
        val vm = createVm(budgetApi = budgetApi, categoryApi = categoryApi)

        vm.checkSessionAndLoad()
        assertEquals(1, categoryApi.calls)
        assertEquals(listOf(12L), vm.eligibleExpenseCategoriesForCreate().map { it.categoryId })

        categoryApi.categories = listOf(expenseCat(12L, "Ăn uống"), expenseCat(25L, "Sách vở"))
        RemoteFinanceCategoryRepository.notifyMutation()
        vm.checkSessionAndLoad()

        assertEquals(2, categoryApi.calls)
        assertEquals(listOf(12L, 25L), vm.eligibleExpenseCategoriesForCreate().map { it.categoryId })
    }
}
