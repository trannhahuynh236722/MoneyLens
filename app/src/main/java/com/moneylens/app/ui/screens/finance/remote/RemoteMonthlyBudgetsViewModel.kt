package com.moneylens.app.ui.screens.finance.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moneylens.app.data.BudgetMutationAction
import com.moneylens.app.data.CreateMonthlyBudgetInput
import com.moneylens.app.data.MAX_MONTHLY_BUDGET_NOTE_LENGTH
import com.moneylens.app.data.MAX_MONTHLY_BUDGET_VND
import com.moneylens.app.data.MonthlyBudgetCreateReconciliationResult
import com.moneylens.app.data.MonthlyBudgetResult
import com.moneylens.app.data.RemoteBudgetScope
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteCategoryBudgetSummary
import com.moneylens.app.data.RemoteFinanceCategory
import com.moneylens.app.data.RemoteFinanceCategoryRepository
import com.moneylens.app.data.RemoteFinanceCategoryState
import com.moneylens.app.data.RemoteMonthlyBudget
import com.moneylens.app.data.RemoteMonthlyBudgetMonthState
import com.moneylens.app.data.RemoteMonthlyBudgetRepository
import com.moneylens.app.data.RemoteMonthlyBudgetSummary
import com.moneylens.app.data.RemoteOverallBudgetSummary
import com.moneylens.app.data.UpdateMonthlyBudgetInput
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.normalizeBudgetNote
import com.moneylens.app.data.parseStrictBudgetYearMonth
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.YearMonth

sealed interface RemoteMonthlyBudgetsUiState {
    data object Idle : RemoteMonthlyBudgetsUiState
    data class Loading(val month: YearMonth) : RemoteMonthlyBudgetsUiState
    data class Loaded(
        val month: YearMonth,
        val budgets: List<RemoteMonthlyBudget>,
        val summary: RemoteMonthlyBudgetSummary?,
        val summaryUnavailableReason: MonthlyBudgetResult<Nothing>? = null,
        val userEmail: String? = null
    ) : RemoteMonthlyBudgetsUiState {
        val isEmptyMonth: Boolean
            get() = budgets.isEmpty() &&
                summary?.overallBudget == null &&
                summary?.categoryBudgets.isNullOrEmpty()
    }
    data object AuthenticationRequired : RemoteMonthlyBudgetsUiState
    data object SessionChanged : RemoteMonthlyBudgetsUiState
    data object Forbidden : RemoteMonthlyBudgetsUiState
    data object NotFound : RemoteMonthlyBudgetsUiState
    data class ValidationError(val message: String) : RemoteMonthlyBudgetsUiState
    data class RateLimited(val message: String) : RemoteMonthlyBudgetsUiState
    data object NetworkError : RemoteMonthlyBudgetsUiState
    data class ServerError(val statusCode: Int) : RemoteMonthlyBudgetsUiState
    data object InvalidResponse : RemoteMonthlyBudgetsUiState
}

sealed interface RemoteBudgetCategoriesUiState {
    data object Idle : RemoteBudgetCategoriesUiState
    data object Loading : RemoteBudgetCategoriesUiState
    data class Loaded(val categories: List<RemoteFinanceCategory>) : RemoteBudgetCategoriesUiState
    data class Failed(val message: String) : RemoteBudgetCategoriesUiState
}

sealed interface RemoteBudgetDetailUiState {
    data object Idle : RemoteBudgetDetailUiState
    data class Loading(val budgetId: Long) : RemoteBudgetDetailUiState
    data class Loaded(val budget: RemoteMonthlyBudget) : RemoteBudgetDetailUiState
    data object AuthenticationRequired : RemoteBudgetDetailUiState
    data object SessionChanged : RemoteBudgetDetailUiState
    data object Forbidden : RemoteBudgetDetailUiState
    data object NotFound : RemoteBudgetDetailUiState
    data object NetworkError : RemoteBudgetDetailUiState
    data class ServerError(val statusCode: Int) : RemoteBudgetDetailUiState
    data object InvalidResponse : RemoteBudgetDetailUiState
}

enum class BudgetEditorMode {
    CREATE_OVERALL,
    CREATE_CATEGORY,
    EDIT
}

data class RemoteBudgetDraft(
    val mode: BudgetEditorMode,
    val month: YearMonth,
    val budgetId: Long? = null,
    val categoryId: Long? = null,
    val categoryName: String? = null,
    val categoryArchived: Boolean = false,
    val limitInput: String = "",
    val noteInput: String = ""
)

sealed interface RemoteBudgetMutationPhase {
    data object Idle : RemoteBudgetMutationPhase
    data class ValidationError(val message: String) : RemoteBudgetMutationPhase
    data class ConfirmationPending(
        val action: BudgetMutationAction,
        val month: YearMonth,
        val budgetId: Long?,
        val categoryId: Long?,
        val scopeLabel: String,
        val limitAmount: Long?,
        val note: String?
    ) : RemoteBudgetMutationPhase
    data class Submitting(val action: BudgetMutationAction) : RemoteBudgetMutationPhase
    data class Success(
        val action: BudgetMutationAction,
        val message: String,
        val budget: RemoteMonthlyBudget? = null
    ) : RemoteBudgetMutationPhase
    data class Rejected(
        val action: BudgetMutationAction,
        val statusCode: Int? = null,
        val message: String
    ) : RemoteBudgetMutationPhase
    data class UncertainCreate(
        val month: YearMonth,
        val categoryId: Long?,
        val expectedLimit: Long,
        val expectedNote: String?,
        val message: String
    ) : RemoteBudgetMutationPhase
    data class ReconciledCreateFound(
        val budget: RemoteMonthlyBudget,
        val matchesSubmittedValues: Boolean,
        val message: String
    ) : RemoteBudgetMutationPhase
    data class ReconciledCreateNotFound(
        val month: YearMonth,
        val categoryId: Long?,
        val message: String
    ) : RemoteBudgetMutationPhase
    data class UncertainModifyOrDelete(
        val action: BudgetMutationAction,
        val budgetId: Long,
        val month: YearMonth,
        val message: String
    ) : RemoteBudgetMutationPhase
    data class SessionChanged(val message: String) : RemoteBudgetMutationPhase
}

/**
 * ViewModel for authenticated remote Monthly Budgets (MVP-05E2B).
 * - Completely isolated from local FinanceStore and TransactionStore (never reads or mutates them).
 * - Preserves CancellationException, binds every read/mutation to the initiating AuthSessionSnapshot loginId,
 *   and discards stale responses on logout, account switch, same-user re-login, or month switch.
 * - Requires explicit user confirmation for POST, PUT, and DELETE, locks against double-submit,
 *   and never auto-retries mutations after timeout, IOException, 401, 429, or 5xx.
 */
class RemoteMonthlyBudgetsViewModel(
    private val budgetRepository: RemoteMonthlyBudgetRepository = RemoteMonthlyBudgetRepository(),
    private val categoryRepository: RemoteFinanceCategoryRepository = RemoteFinanceCategoryRepository(),
    private val sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() },
    private val userEmailProvider: () -> String? = { AuthSessionStore.currentUser?.email },
    initialMonthProvider: () -> YearMonth = { YearMonth.now() },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val _selectedMonth = MutableStateFlow(initialMonthProvider())
    val selectedMonth: StateFlow<YearMonth> = _selectedMonth.asStateFlow()

    private val _uiState = MutableStateFlow<RemoteMonthlyBudgetsUiState>(RemoteMonthlyBudgetsUiState.Idle)
    val uiState: StateFlow<RemoteMonthlyBudgetsUiState> = _uiState.asStateFlow()

    private val _categoriesState =
        MutableStateFlow<RemoteBudgetCategoriesUiState>(RemoteBudgetCategoriesUiState.Idle)
    val categoriesState: StateFlow<RemoteBudgetCategoriesUiState> = _categoriesState.asStateFlow()

    private val _detailState =
        MutableStateFlow<RemoteBudgetDetailUiState>(RemoteBudgetDetailUiState.Idle)
    val detailState: StateFlow<RemoteBudgetDetailUiState> = _detailState.asStateFlow()

    private val _editorDraft = MutableStateFlow<RemoteBudgetDraft?>(null)
    val editorDraft: StateFlow<RemoteBudgetDraft?> = _editorDraft.asStateFlow()

    private val _mutationPhase = MutableStateFlow<RemoteBudgetMutationPhase>(RemoteBudgetMutationPhase.Idle)
    val mutationPhase: StateFlow<RemoteBudgetMutationPhase> = _mutationPhase.asStateFlow()

    private val mutationLock = Any()
    private var loadedSessionOwner: AuthSessionSnapshot? = null
    private var loadedCategoriesOwner: AuthSessionSnapshot? = null

    private var activeMonthLoadJob: Job? = null
    private var activeCategoriesJob: Job? = null
    private var activeDetailJob: Job? = null
    private var activeMutationJob: Job? = null
    private var activeReconcileJob: Job? = null

    private var sessionRevision = 0L
    private var monthLoadRequestToken = 0L
    private var categoriesRequestToken = 0L
    private var detailRequestToken = 0L

    init {
        viewModelScope.launch(dispatcher) {
            RemoteFinanceCategoryRepository.globalMutationEvents.collect {
                loadedCategoriesOwner = null
            }
        }
    }

    fun checkSessionAndLoad(forceRefresh: Boolean = false) {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            clearForSessionSwitch()
        }

        val currentMonth = _selectedMonth.value
        val currentUi = _uiState.value
        val alreadyLoadedSameMonth = !forceRefresh &&
            loadedSessionOwner?.sameLogin(currentSession) == true &&
            currentUi is RemoteMonthlyBudgetsUiState.Loaded &&
            currentUi.month == currentMonth

        loadedSessionOwner = currentSession
        if (!alreadyLoadedSameMonth) {
            loadMonthInternal(currentSession, currentMonth)
        }
        loadCategoriesIfNeeded(currentSession, force = forceRefresh)
    }

    fun refresh() {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            clearForSessionSwitch()
        }
        loadedSessionOwner = currentSession
        loadMonthInternal(currentSession, _selectedMonth.value)
        loadCategoriesIfNeeded(currentSession, force = true)
    }

    fun retry() = refresh()

    fun selectMonth(month: YearMonth) {
        val currentSession = sessionProvider()
        _selectedMonth.value = month
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            clearForSessionSwitch()
        }
        loadedSessionOwner = currentSession
        if (_editorDraft.value != null && _mutationPhase.value !is RemoteBudgetMutationPhase.Submitting) {
            _editorDraft.value = null
            if (_mutationPhase.value is RemoteBudgetMutationPhase.ConfirmationPending ||
                _mutationPhase.value is RemoteBudgetMutationPhase.ValidationError
            ) {
                _mutationPhase.value = RemoteBudgetMutationPhase.Idle
            }
        }
        loadMonthInternal(currentSession, month)
    }

    fun previousMonth() = selectMonth(_selectedMonth.value.minusMonths(1))

    fun nextMonth() = selectMonth(_selectedMonth.value.plusMonths(1))

    fun loadBudgetDetail(budgetId: Long) {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            clearForSessionSwitch()
        }
        if (budgetId <= 0L) {
            _detailState.value = RemoteBudgetDetailUiState.NotFound
            return
        }
        loadedSessionOwner = currentSession
        activeDetailJob?.cancel()
        val requestToken = ++detailRequestToken
        val capturedRevision = sessionRevision
        activeDetailJob = viewModelScope.launch(dispatcher) {
            _detailState.value = RemoteBudgetDetailUiState.Loading(budgetId)
            val result = budgetRepository.getBudget(budgetId, boundSession = currentSession)
            if (requestToken != detailRequestToken || capturedRevision != sessionRevision) {
                return@launch
            }
            val activeSession = sessionProvider()
            if (activeSession == null) {
                clearForLogout()
                return@launch
            }
            if (!activeSession.sameLogin(currentSession)) {
                clearForSessionSwitch()
                return@launch
            }
            _detailState.value = when (result) {
                is MonthlyBudgetResult.Success -> RemoteBudgetDetailUiState.Loaded(result.data)
                MonthlyBudgetResult.AuthenticationRequired -> RemoteBudgetDetailUiState.AuthenticationRequired
                MonthlyBudgetResult.SessionChanged -> RemoteBudgetDetailUiState.SessionChanged
                MonthlyBudgetResult.Forbidden -> RemoteBudgetDetailUiState.Forbidden
                MonthlyBudgetResult.NotFound -> RemoteBudgetDetailUiState.NotFound
                MonthlyBudgetResult.NetworkError -> RemoteBudgetDetailUiState.NetworkError
                is MonthlyBudgetResult.ServerError -> RemoteBudgetDetailUiState.ServerError(result.statusCode)
                is MonthlyBudgetResult.RateLimited -> RemoteBudgetDetailUiState.ServerError(429)
                is MonthlyBudgetResult.ValidationError,
                is MonthlyBudgetResult.Conflict,
                is MonthlyBudgetResult.UncertainOutcome,
                MonthlyBudgetResult.InvalidResponse -> RemoteBudgetDetailUiState.InvalidResponse
            }
        }
    }

    fun dismissBudgetDetail() {
        detailRequestToken++
        activeDetailJob?.cancel()
        activeDetailJob = null
        _detailState.value = RemoteBudgetDetailUiState.Idle
    }

    fun eligibleExpenseCategoriesForCreate(month: YearMonth = _selectedMonth.value): List<RemoteFinanceCategory> {
        val loadedCategories = (_categoriesState.value as? RemoteBudgetCategoriesUiState.Loaded)?.categories
            ?: return emptyList()
        val existingCategoryIds = ((_uiState.value as? RemoteMonthlyBudgetsUiState.Loaded)
            ?.takeIf { it.month == month }
            ?.let { loaded ->
                val fromBudgets = loaded.budgets.mapNotNull { it.categoryId }
                val fromSummary = loaded.summary?.categoryBudgets?.map { it.categoryId }.orEmpty()
                (fromBudgets + fromSummary).toSet()
            }) ?: emptySet()

        return loadedCategories.filter { category ->
            category.type == RemoteCategoryType.EXPENSE &&
                category.active &&
                !category.archived &&
                category.categoryId !in existingCategoryIds
        }
    }

    fun categoryVisualMap(): Map<Long, RemoteFinanceCategory> =
        (_categoriesState.value as? RemoteBudgetCategoriesUiState.Loaded)
            ?.categories
            ?.associateBy { it.categoryId }
            ?: emptyMap()

    fun openCreateOverallEditor() {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteBudgetMutationPhase.Submitting) return
            val session = sessionProvider()
            if (session == null) {
                clearForLogout()
                return
            }
            _mutationPhase.value = RemoteBudgetMutationPhase.Idle
            _editorDraft.value = RemoteBudgetDraft(
                mode = BudgetEditorMode.CREATE_OVERALL,
                month = _selectedMonth.value,
                budgetId = null,
                categoryId = null,
                categoryName = null,
                categoryArchived = false,
                limitInput = "",
                noteInput = ""
            )
        }
    }

    fun openCreateCategoryEditor(initialCategoryId: Long? = null) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteBudgetMutationPhase.Submitting) return
            val session = sessionProvider()
            if (session == null) {
                clearForLogout()
                return
            }
            loadCategoriesIfNeeded(session, force = _categoriesState.value !is RemoteBudgetCategoriesUiState.Loaded)
            val eligible = eligibleExpenseCategoriesForCreate(_selectedMonth.value)
            val chosen = eligible.firstOrNull { it.categoryId == initialCategoryId } ?: eligible.firstOrNull()
            _mutationPhase.value = RemoteBudgetMutationPhase.Idle
            _editorDraft.value = RemoteBudgetDraft(
                mode = BudgetEditorMode.CREATE_CATEGORY,
                month = _selectedMonth.value,
                budgetId = null,
                categoryId = chosen?.categoryId,
                categoryName = chosen?.name,
                categoryArchived = false,
                limitInput = "",
                noteInput = ""
            )
        }
    }

    fun openEditEditor(budget: RemoteMonthlyBudget) {
        val parsedMonth = parseStrictBudgetYearMonth(budget.month) ?: return
        openEditInternal(
            budgetId = budget.budgetId,
            month = parsedMonth,
            categoryId = budget.categoryId,
            categoryName = budget.categoryName,
            categoryArchived = budget.categoryArchived == true,
            limitAmount = budget.limitAmount,
            note = budget.note
        )
    }

    fun openEditOverall(overall: RemoteOverallBudgetSummary) {
        val parsedMonth = parseStrictBudgetYearMonth(overall.month) ?: return
        openEditInternal(
            budgetId = overall.budgetId,
            month = parsedMonth,
            categoryId = null,
            categoryName = null,
            categoryArchived = false,
            limitAmount = overall.limitAmount,
            note = overall.note
        )
    }

    fun openEditCategory(categoryBudget: RemoteCategoryBudgetSummary) {
        val parsedMonth = parseStrictBudgetYearMonth(categoryBudget.month) ?: return
        openEditInternal(
            budgetId = categoryBudget.budgetId,
            month = parsedMonth,
            categoryId = categoryBudget.categoryId,
            categoryName = categoryBudget.categoryName,
            categoryArchived = categoryBudget.categoryArchived,
            limitAmount = categoryBudget.limitAmount,
            note = categoryBudget.note
        )
    }

    private fun openEditInternal(
        budgetId: Long,
        month: YearMonth,
        categoryId: Long?,
        categoryName: String?,
        categoryArchived: Boolean,
        limitAmount: Long,
        note: String?
    ) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteBudgetMutationPhase.Submitting) return
            if (sessionProvider() == null) {
                clearForLogout()
                return
            }
            _mutationPhase.value = RemoteBudgetMutationPhase.Idle
            _editorDraft.value = RemoteBudgetDraft(
                mode = BudgetEditorMode.EDIT,
                month = month,
                budgetId = budgetId,
                categoryId = categoryId,
                categoryName = categoryName,
                categoryArchived = categoryArchived,
                limitInput = limitAmount.toString(),
                noteInput = note.orEmpty()
            )
        }
    }

    fun closeEditor() {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteBudgetMutationPhase.Submitting) return
            _editorDraft.value = null
            if (_mutationPhase.value is RemoteBudgetMutationPhase.ValidationError ||
                _mutationPhase.value is RemoteBudgetMutationPhase.ConfirmationPending
            ) {
                _mutationPhase.value = RemoteBudgetMutationPhase.Idle
            }
        }
    }

    fun selectEditorCategory(categoryId: Long) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteBudgetMutationPhase.Submitting) return
            val current = _editorDraft.value ?: return
            if (current.mode != BudgetEditorMode.CREATE_CATEGORY) return
            val match = eligibleExpenseCategoriesForCreate(current.month)
                .firstOrNull { it.categoryId == categoryId }
                ?: return
            _editorDraft.value = current.copy(
                categoryId = match.categoryId,
                categoryName = match.name
            )
            if (_mutationPhase.value is RemoteBudgetMutationPhase.ValidationError ||
                _mutationPhase.value is RemoteBudgetMutationPhase.ConfirmationPending
            ) {
                _mutationPhase.value = RemoteBudgetMutationPhase.Idle
            }
        }
    }

    fun updateEditorLimitInput(input: String) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteBudgetMutationPhase.Submitting) return
            val current = _editorDraft.value ?: return
            _editorDraft.value = current.copy(limitInput = input)
            if (_mutationPhase.value is RemoteBudgetMutationPhase.ValidationError ||
                _mutationPhase.value is RemoteBudgetMutationPhase.ConfirmationPending
            ) {
                _mutationPhase.value = RemoteBudgetMutationPhase.Idle
            }
        }
    }

    fun updateEditorNoteInput(input: String) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteBudgetMutationPhase.Submitting) return
            val current = _editorDraft.value ?: return
            _editorDraft.value = current.copy(noteInput = input)
            if (_mutationPhase.value is RemoteBudgetMutationPhase.ValidationError ||
                _mutationPhase.value is RemoteBudgetMutationPhase.ConfirmationPending
            ) {
                _mutationPhase.value = RemoteBudgetMutationPhase.Idle
            }
        }
    }

    fun requestSaveConfirmation() {
        synchronized(mutationLock) {
            val currentSession = sessionProvider()
            if (currentSession == null) {
                clearForLogout()
                return
            }
            if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
                clearForSessionSwitch()
                return
            }
            if (_mutationPhase.value is RemoteBudgetMutationPhase.Submitting) return
            val draft = _editorDraft.value ?: return

            when (val validation = validateDraft(draft)) {
                is DraftValidation.Invalid -> {
                    _mutationPhase.value = RemoteBudgetMutationPhase.ValidationError(validation.message)
                }
                is DraftValidation.Valid -> {
                    val action = if (draft.mode == BudgetEditorMode.EDIT) {
                        BudgetMutationAction.UPDATE
                    } else {
                        BudgetMutationAction.CREATE
                    }
                    _mutationPhase.value = RemoteBudgetMutationPhase.ConfirmationPending(
                        action = action,
                        month = draft.month,
                        budgetId = draft.budgetId,
                        categoryId = draft.categoryId,
                        scopeLabel = validation.scopeLabel,
                        limitAmount = validation.limitAmount,
                        note = validation.normalizedNote
                    )
                }
            }
        }
    }

    fun requestDeleteConfirmation(
        budgetId: Long,
        scopeLabel: String,
        month: YearMonth = _selectedMonth.value,
        categoryId: Long? = null,
        limitAmount: Long? = null
    ) {
        synchronized(mutationLock) {
            val currentSession = sessionProvider()
            if (currentSession == null) {
                clearForLogout()
                return
            }
            if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
                clearForSessionSwitch()
                return
            }
            if (_mutationPhase.value is RemoteBudgetMutationPhase.Submitting) return
            if (budgetId <= 0L) {
                _mutationPhase.value = RemoteBudgetMutationPhase.ValidationError("Ngân sách không hợp lệ.")
                return
            }
            _mutationPhase.value = RemoteBudgetMutationPhase.ConfirmationPending(
                action = BudgetMutationAction.DELETE,
                month = month,
                budgetId = budgetId,
                categoryId = categoryId,
                scopeLabel = scopeLabel,
                limitAmount = limitAmount,
                note = null
            )
        }
    }

    fun dismissConfirmation() {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteBudgetMutationPhase.ConfirmationPending) {
                _mutationPhase.value = RemoteBudgetMutationPhase.Idle
            }
        }
    }

    fun clearMutationFeedback() {
        synchronized(mutationLock) {
            if (_mutationPhase.value !is RemoteBudgetMutationPhase.Submitting) {
                _mutationPhase.value = RemoteBudgetMutationPhase.Idle
            }
        }
    }

    fun confirmPendingMutation() {
        val currentSession: AuthSessionSnapshot
        val pending: RemoteBudgetMutationPhase.ConfirmationPending
        val capturedRevision: Long

        synchronized(mutationLock) {
            val session = sessionProvider()
            if (session == null) {
                clearForLogout()
                return
            }
            if (loadedSessionOwner != null && !session.sameLogin(loadedSessionOwner)) {
                clearForSessionSwitch()
                return
            }
            if (_mutationPhase.value is RemoteBudgetMutationPhase.Submitting) return
            pending = _mutationPhase.value as? RemoteBudgetMutationPhase.ConfirmationPending ?: return

            if (pending.action != BudgetMutationAction.DELETE) {
                val draft = _editorDraft.value
                if (draft == null || draft.month != pending.month || draft.categoryId != pending.categoryId) {
                    _mutationPhase.value = RemoteBudgetMutationPhase.ValidationError(
                        "Thông tin ngân sách đã thay đổi. Vui lòng kiểm tra và xác nhận lại."
                    )
                    return
                }
                val revalidation = validateDraft(draft)
                if (revalidation is DraftValidation.Invalid) {
                    _mutationPhase.value = RemoteBudgetMutationPhase.ValidationError(revalidation.message)
                    return
                }
                val valid = revalidation as DraftValidation.Valid
                if (valid.limitAmount != pending.limitAmount || valid.normalizedNote != pending.note) {
                    _mutationPhase.value = RemoteBudgetMutationPhase.ValidationError(
                        "Thông tin ngân sách vừa thay đổi. Vui lòng xác nhận lại."
                    )
                    return
                }
            }

            currentSession = session
            loadedSessionOwner = session
            capturedRevision = sessionRevision
            _mutationPhase.value = RemoteBudgetMutationPhase.Submitting(pending.action)
        }

        activeMutationJob = viewModelScope.launch(dispatcher) {
            when (pending.action) {
                BudgetMutationAction.CREATE -> {
                    val limit = pending.limitAmount ?: return@launch
                    val res = budgetRepository.createBudget(
                        input = CreateMonthlyBudgetInput(
                            month = pending.month.toString(),
                            categoryId = pending.categoryId,
                            limitAmount = limit,
                            note = pending.note
                        ),
                        boundSession = currentSession
                    )
                    handleMutationResult(
                        action = BudgetMutationAction.CREATE,
                        pending = pending,
                        capturedSession = currentSession,
                        capturedRevision = capturedRevision,
                        result = res
                    )
                }
                BudgetMutationAction.UPDATE -> {
                    val budgetId = pending.budgetId ?: return@launch
                    val limit = pending.limitAmount ?: return@launch
                    val res = budgetRepository.updateBudget(
                        budgetId = budgetId,
                        input = UpdateMonthlyBudgetInput(
                            limitAmount = limit,
                            note = pending.note
                        ),
                        boundSession = currentSession
                    )
                    handleMutationResult(
                        action = BudgetMutationAction.UPDATE,
                        pending = pending,
                        capturedSession = currentSession,
                        capturedRevision = capturedRevision,
                        result = res
                    )
                }
                BudgetMutationAction.DELETE -> {
                    val budgetId = pending.budgetId ?: return@launch
                    val res = budgetRepository.deleteBudget(
                        budgetId = budgetId,
                        boundSession = currentSession
                    )
                    handleMutationResult(
                        action = BudgetMutationAction.DELETE,
                        pending = pending,
                        capturedSession = currentSession,
                        capturedRevision = capturedRevision,
                        result = res
                    )
                }
            }
        }
    }

    private suspend fun <T> handleMutationResult(
        action: BudgetMutationAction,
        pending: RemoteBudgetMutationPhase.ConfirmationPending,
        capturedSession: AuthSessionSnapshot,
        capturedRevision: Long,
        result: MonthlyBudgetResult<T>
    ) {
        if (capturedRevision != sessionRevision) return
        val activeSession = sessionProvider()
        if (activeSession == null) {
            clearForLogout()
            return
        }
        if (!activeSession.sameLogin(capturedSession)) {
            clearForSessionSwitch()
            return
        }

        when (result) {
            is MonthlyBudgetResult.Success -> {
                val createdOrUpdated = result.data as? RemoteMonthlyBudget
                val monthMatchesActive = _selectedMonth.value == pending.month
                if (createdOrUpdated != null && createdOrUpdated.month != pending.month.toString()) {
                    _mutationPhase.value = RemoteBudgetMutationPhase.Rejected(
                        action = action,
                        message = "Phản hồi ngân sách không khớp tháng đã thao tác."
                    )
                    return
                }
                _editorDraft.value = null
                if (action == BudgetMutationAction.DELETE &&
                    (_detailState.value as? RemoteBudgetDetailUiState.Loaded)?.budget?.budgetId == pending.budgetId
                ) {
                    _detailState.value = RemoteBudgetDetailUiState.Idle
                }
                val successMsg = when (action) {
                    BudgetMutationAction.CREATE -> "Đã tạo ngân sách ${pending.scopeLabel}."
                    BudgetMutationAction.UPDATE -> "Đã cập nhật ngân sách ${pending.scopeLabel}."
                    BudgetMutationAction.DELETE -> "Đã xóa ngân sách ${pending.scopeLabel}."
                }
                _mutationPhase.value = if (monthMatchesActive) {
                    RemoteBudgetMutationPhase.Success(
                        action = action,
                        message = successMsg,
                        budget = createdOrUpdated
                    )
                } else {
                    // Never mark a previous month's response as the current month's state; reload active month.
                    RemoteBudgetMutationPhase.Idle
                }
                loadMonthSync(activeSession, _selectedMonth.value)
            }
            is MonthlyBudgetResult.UncertainOutcome -> {
                if (action == BudgetMutationAction.CREATE && pending.limitAmount != null) {
                    _mutationPhase.value = RemoteBudgetMutationPhase.UncertainCreate(
                        month = pending.month,
                        categoryId = pending.categoryId,
                        expectedLimit = pending.limitAmount,
                        expectedNote = pending.note,
                        message = result.message
                    )
                } else {
                    _mutationPhase.value = RemoteBudgetMutationPhase.UncertainModifyOrDelete(
                        action = action,
                        budgetId = pending.budgetId ?: 0L,
                        month = pending.month,
                        message = result.message
                    )
                }
            }
            is MonthlyBudgetResult.Conflict -> {
                _mutationPhase.value = RemoteBudgetMutationPhase.Rejected(
                    action = action,
                    statusCode = 409,
                    message = result.message ?: when (action) {
                        BudgetMutationAction.CREATE ->
                            "Ngân sách cho tháng và phạm vi này đã tồn tại hoặc danh mục đã bị lưu trữ."
                        BudgetMutationAction.UPDATE ->
                            "Không thể cập nhật ngân sách do xung đột dữ liệu trên máy chủ."
                        BudgetMutationAction.DELETE ->
                            "Không thể xóa ngân sách do xung đột trạng thái trên máy chủ."
                    }
                )
                loadMonthSync(activeSession, _selectedMonth.value)
            }
            is MonthlyBudgetResult.ValidationError -> {
                _mutationPhase.value = RemoteBudgetMutationPhase.Rejected(
                    action = action,
                    statusCode = 400,
                    message = result.message ?: "Thông tin ngân sách không được máy chủ chấp nhận."
                )
            }
            MonthlyBudgetResult.NotFound -> {
                _mutationPhase.value = RemoteBudgetMutationPhase.Rejected(
                    action = action,
                    statusCode = 404,
                    message = if (action == BudgetMutationAction.CREATE) {
                        "Không tìm thấy danh mục trên máy chủ hoặc danh mục không thuộc tài khoản."
                    } else {
                        "Ngân sách không còn tồn tại trên máy chủ."
                    }
                )
                loadMonthSync(activeSession, _selectedMonth.value)
            }
            MonthlyBudgetResult.Forbidden -> {
                _mutationPhase.value = RemoteBudgetMutationPhase.Rejected(
                    action = action,
                    statusCode = 403,
                    message = "Tài khoản không có quyền thực hiện thao tác ngân sách này."
                )
            }
            MonthlyBudgetResult.AuthenticationRequired -> {
                _mutationPhase.value = RemoteBudgetMutationPhase.Rejected(
                    action = action,
                    statusCode = 401,
                    message = "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại."
                )
            }
            is MonthlyBudgetResult.RateLimited -> {
                _mutationPhase.value = RemoteBudgetMutationPhase.Rejected(
                    action = action,
                    statusCode = 429,
                    message = result.message
                        ?: "Bạn thao tác quá nhanh (429). Ứng dụng không tự động gửi lại — vui lòng kiểm tra lại trước khi thử tiếp."
                )
            }
            is MonthlyBudgetResult.ServerError -> {
                _mutationPhase.value = RemoteBudgetMutationPhase.Rejected(
                    action = action,
                    statusCode = result.statusCode,
                    message = result.message
                        ?: "Máy chủ gặp lỗi (${result.statusCode}). Ứng dụng không tự động gửi lại — hãy làm mới dữ liệu máy chủ trước khi thử tiếp."
                )
            }
            MonthlyBudgetResult.NetworkError -> {
                if (action == BudgetMutationAction.CREATE && pending.limitAmount != null) {
                    _mutationPhase.value = RemoteBudgetMutationPhase.UncertainCreate(
                        month = pending.month,
                        categoryId = pending.categoryId,
                        expectedLimit = pending.limitAmount,
                        expectedNote = pending.note,
                        message = "Mất kết nối mạng trước khi hoàn tất tạo ngân sách."
                    )
                } else {
                    _mutationPhase.value = RemoteBudgetMutationPhase.UncertainModifyOrDelete(
                        action = action,
                        budgetId = pending.budgetId ?: 0L,
                        month = pending.month,
                        message = "Mất kết nối mạng trước khi hoàn tất thao tác trên máy chủ."
                    )
                }
            }
            MonthlyBudgetResult.InvalidResponse -> {
                _mutationPhase.value = RemoteBudgetMutationPhase.Rejected(
                    action = action,
                    message = "Phản hồi từ máy chủ không hợp lệ. Vui lòng làm mới danh sách để kiểm tra."
                )
            }
            MonthlyBudgetResult.SessionChanged -> {
                clearForSessionSwitch()
            }
        }
    }

    /**
     * Explicit read-only reconciliation after an uncertain POST /api/v1/finance/budgets.
     * Uses GET /budgets?month=... to inspect whether the budget exists and whether its server ID
     * and actual limit/note match what was submitted. Never resends POST automatically.
     */
    fun reconcileUncertainCreate() {
        val currentSession: AuthSessionSnapshot
        val uncertain: RemoteBudgetMutationPhase.UncertainCreate
        val capturedRevision: Long

        synchronized(mutationLock) {
            val session = sessionProvider()
            if (session == null) {
                clearForLogout()
                return
            }
            if (loadedSessionOwner != null && !session.sameLogin(loadedSessionOwner)) {
                clearForSessionSwitch()
                return
            }
            if (_mutationPhase.value is RemoteBudgetMutationPhase.Submitting) return
            uncertain = _mutationPhase.value as? RemoteBudgetMutationPhase.UncertainCreate ?: return
            currentSession = session
            capturedRevision = sessionRevision
        }

        activeReconcileJob?.cancel()
        activeReconcileJob = viewModelScope.launch(dispatcher) {
            when (
                val res = budgetRepository.reconcileCreatedBudget(
                    month = uncertain.month.toString(),
                    categoryId = uncertain.categoryId,
                    boundSession = currentSession
                )
            ) {
                is MonthlyBudgetCreateReconciliationResult.Found -> {
                    if (capturedRevision != sessionRevision) return@launch
                    val activeSession = sessionProvider()
                    if (activeSession == null) {
                        clearForLogout()
                        return@launch
                    }
                    if (!activeSession.sameLogin(currentSession)) {
                        clearForSessionSwitch()
                        return@launch
                    }
                    val found = res.budget
                    val matchesValues = found.limitAmount == uncertain.expectedLimit &&
                        found.note == uncertain.expectedNote
                    _editorDraft.value = null
                    _mutationPhase.value = RemoteBudgetMutationPhase.ReconciledCreateFound(
                        budget = found,
                        matchesSubmittedValues = matchesValues,
                        message = if (matchesValues) {
                            "Đã đối chiếu (ID #${found.budgetId}): ngân sách đã được máy chủ ghi nhận với hạn mức và ghi chú khớp yêu cầu."
                        } else {
                            "Đã tìm thấy ngân sách cùng phạm vi trên máy chủ (ID #${found.budgetId}), nhưng hạn mức/ghi chú khác với yêu cầu vừa gửi. Hãy kiểm tra trước khi chỉnh sửa."
                        }
                    )
                    loadMonthSync(activeSession, _selectedMonth.value)
                }
                is MonthlyBudgetCreateReconciliationResult.NotFoundInMonth -> {
                    if (capturedRevision != sessionRevision) return@launch
                    val activeSession = sessionProvider()
                    if (activeSession == null) {
                        clearForLogout()
                        return@launch
                    }
                    if (!activeSession.sameLogin(currentSession)) {
                        clearForSessionSwitch()
                        return@launch
                    }
                    _mutationPhase.value = RemoteBudgetMutationPhase.ReconciledCreateNotFound(
                        month = uncertain.month,
                        categoryId = uncertain.categoryId,
                        message = "Không thấy ngân sách cho phạm vi này trong danh sách hiện tại của tháng ${uncertain.month} (${res.inspectedCount} mục). Lưu ý: sự vắng mặt này chưa mặc định chứng minh yêu cầu trước đó đã thất bại; bạn có thể kiểm tra lại hoặc tự quyết định gửi lại."
                    )
                    loadMonthSync(activeSession, _selectedMonth.value)
                }
                is MonthlyBudgetCreateReconciliationResult.Failed -> {
                    if (capturedRevision != sessionRevision) return@launch
                    val activeSession = sessionProvider()
                    if (activeSession == null) {
                        clearForLogout()
                        return@launch
                    }
                    if (!activeSession.sameLogin(currentSession)) {
                        clearForSessionSwitch()
                        return@launch
                    }
                    when (res.failure) {
                        MonthlyBudgetResult.AuthenticationRequired -> {
                            _mutationPhase.value = RemoteBudgetMutationPhase.Rejected(
                                action = BudgetMutationAction.CREATE,
                                statusCode = 401,
                                message = "Phiên đăng nhập đã hết hạn khi kiểm tra trạng thái. Vui lòng đăng nhập lại."
                            )
                        }
                        MonthlyBudgetResult.SessionChanged -> clearForSessionSwitch()
                        else -> {
                            _mutationPhase.value = uncertain.copy(
                                message = "Chưa thể kiểm tra danh sách từ máy chủ lúc này. Hãy thử đối chiếu lại."
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Explicit read-only refresh after an uncertain PUT or DELETE so the user sees authoritative
     * server state before deciding whether to submit another mutation.
     */
    fun refreshAfterUncertainMutation() {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            clearForSessionSwitch()
            return
        }
        loadedSessionOwner = currentSession
        _editorDraft.value = null
        _mutationPhase.value = RemoteBudgetMutationPhase.Idle
        loadMonthInternal(currentSession, _selectedMonth.value)
    }

    private fun loadMonthInternal(session: AuthSessionSnapshot, targetMonth: YearMonth) {
        activeMonthLoadJob?.cancel()
        val requestToken = ++monthLoadRequestToken
        val capturedRevision = sessionRevision
        activeMonthLoadJob = viewModelScope.launch(dispatcher) {
            _uiState.value = RemoteMonthlyBudgetsUiState.Loading(targetMonth)
            val result = budgetRepository.loadMonth(
                month = targetMonth.toString(),
                boundSession = session
            )
            if (requestToken != monthLoadRequestToken ||
                capturedRevision != sessionRevision ||
                _selectedMonth.value != targetMonth
            ) {
                return@launch
            }
            val activeSession = sessionProvider()
            if (activeSession == null) {
                clearForLogout()
                return@launch
            }
            if (!activeSession.sameLogin(session)) {
                clearForSessionSwitch()
                return@launch
            }
            applyMonthState(targetMonth, result)
        }
    }

    private suspend fun loadMonthSync(session: AuthSessionSnapshot, targetMonth: YearMonth) {
        val requestToken = ++monthLoadRequestToken
        val capturedRevision = sessionRevision
        val result = budgetRepository.loadMonth(
            month = targetMonth.toString(),
            boundSession = session
        )
        if (requestToken != monthLoadRequestToken ||
            capturedRevision != sessionRevision ||
            _selectedMonth.value != targetMonth
        ) {
            return
        }
        val activeSession = sessionProvider()
        if (activeSession == null) {
            clearForLogout()
            return
        }
        if (!activeSession.sameLogin(session)) {
            clearForSessionSwitch()
            return
        }
        applyMonthState(targetMonth, result)
    }

    private fun applyMonthState(targetMonth: YearMonth, result: RemoteMonthlyBudgetMonthState) {
        _uiState.value = when (result) {
            is RemoteMonthlyBudgetMonthState.Success -> RemoteMonthlyBudgetsUiState.Loaded(
                month = targetMonth,
                budgets = result.budgets,
                summary = result.summary,
                summaryUnavailableReason = null,
                userEmail = userEmailProvider()
            )
            is RemoteMonthlyBudgetMonthState.SummaryUnavailable -> RemoteMonthlyBudgetsUiState.Loaded(
                month = targetMonth,
                budgets = result.budgets,
                summary = null,
                summaryUnavailableReason = result.reason,
                userEmail = userEmailProvider()
            )
            RemoteMonthlyBudgetMonthState.AuthenticationRequired -> {
                loadedSessionOwner = null
                RemoteMonthlyBudgetsUiState.AuthenticationRequired
            }
            RemoteMonthlyBudgetMonthState.SessionChanged -> {
                loadedSessionOwner = null
                RemoteMonthlyBudgetsUiState.SessionChanged
            }
            RemoteMonthlyBudgetMonthState.Forbidden -> RemoteMonthlyBudgetsUiState.Forbidden
            RemoteMonthlyBudgetMonthState.NotFound -> RemoteMonthlyBudgetsUiState.NotFound
            is RemoteMonthlyBudgetMonthState.ValidationError -> RemoteMonthlyBudgetsUiState.ValidationError(
                result.message ?: "Tháng ngân sách không hợp lệ."
            )
            is RemoteMonthlyBudgetMonthState.RateLimited -> RemoteMonthlyBudgetsUiState.RateLimited(
                result.message ?: "Quá nhiều yêu cầu tải ngân sách. Vui lòng thử lại sau."
            )
            RemoteMonthlyBudgetMonthState.NetworkError -> RemoteMonthlyBudgetsUiState.NetworkError
            is RemoteMonthlyBudgetMonthState.ServerError -> RemoteMonthlyBudgetsUiState.ServerError(result.statusCode)
            RemoteMonthlyBudgetMonthState.InvalidResponse -> RemoteMonthlyBudgetsUiState.InvalidResponse
            RemoteMonthlyBudgetMonthState.Idle -> RemoteMonthlyBudgetsUiState.Idle
            RemoteMonthlyBudgetMonthState.Loading -> RemoteMonthlyBudgetsUiState.Loading(targetMonth)
        }
    }

    private fun loadCategoriesIfNeeded(session: AuthSessionSnapshot, force: Boolean) {
        if (!force &&
            loadedCategoriesOwner?.sameLogin(session) == true &&
            _categoriesState.value is RemoteBudgetCategoriesUiState.Loaded
        ) {
            return
        }
        activeCategoriesJob?.cancel()
        val requestToken = ++categoriesRequestToken
        val capturedRevision = sessionRevision
        activeCategoriesJob = viewModelScope.launch(dispatcher) {
            _categoriesState.value = RemoteBudgetCategoriesUiState.Loading
            val res = categoryRepository.load(type = null, includeArchived = true)
            if (requestToken != categoriesRequestToken || capturedRevision != sessionRevision) {
                return@launch
            }
            val activeSession = sessionProvider()
            if (activeSession == null) {
                clearForLogout()
                return@launch
            }
            if (!activeSession.sameLogin(session)) {
                clearForSessionSwitch()
                return@launch
            }
            when (res) {
                is RemoteFinanceCategoryState.Success -> {
                    loadedCategoriesOwner = activeSession
                    _categoriesState.value = RemoteBudgetCategoriesUiState.Loaded(res.categories)
                    val currentDraft = _editorDraft.value
                    if (currentDraft != null &&
                        currentDraft.mode == BudgetEditorMode.CREATE_CATEGORY &&
                        currentDraft.categoryId == null
                    ) {
                        val firstEligible = eligibleExpenseCategoriesForCreate(currentDraft.month).firstOrNull()
                        if (firstEligible != null) {
                            _editorDraft.value = currentDraft.copy(
                                categoryId = firstEligible.categoryId,
                                categoryName = firstEligible.name
                            )
                        }
                    }
                }
                RemoteFinanceCategoryState.AuthenticationRequired -> {
                    loadedCategoriesOwner = null
                    _categoriesState.value = RemoteBudgetCategoriesUiState.Failed(
                        "Phiên đăng nhập hết hạn khi tải danh mục."
                    )
                }
                RemoteFinanceCategoryState.SessionChanged -> {
                    loadedCategoriesOwner = null
                }
                else -> {
                    _categoriesState.value = RemoteBudgetCategoriesUiState.Failed(
                        "Không tải được danh mục máy chủ. Vui lòng thử lại."
                    )
                }
            }
        }
    }

    fun clearForLogout() {
        synchronized(mutationLock) {
            sessionRevision++
            monthLoadRequestToken++
            categoriesRequestToken++
            detailRequestToken++
            activeMonthLoadJob?.cancel()
            activeCategoriesJob?.cancel()
            activeDetailJob?.cancel()
            activeMutationJob?.cancel()
            activeReconcileJob?.cancel()
            activeMonthLoadJob = null
            activeCategoriesJob = null
            activeDetailJob = null
            activeMutationJob = null
            activeReconcileJob = null
            loadedSessionOwner = null
            loadedCategoriesOwner = null
            budgetRepository.clearInMemoryState()
            categoryRepository.clearInMemoryState()
            _uiState.value = RemoteMonthlyBudgetsUiState.AuthenticationRequired
            _categoriesState.value = RemoteBudgetCategoriesUiState.Idle
            _detailState.value = RemoteBudgetDetailUiState.Idle
            _editorDraft.value = null
            _mutationPhase.value = RemoteBudgetMutationPhase.Idle
        }
    }

    private fun clearForSessionSwitch() {
        synchronized(mutationLock) {
            sessionRevision++
            monthLoadRequestToken++
            categoriesRequestToken++
            detailRequestToken++
            activeMonthLoadJob?.cancel()
            activeCategoriesJob?.cancel()
            activeDetailJob?.cancel()
            activeMutationJob?.cancel()
            activeReconcileJob?.cancel()
            activeMonthLoadJob = null
            activeCategoriesJob = null
            activeDetailJob = null
            activeMutationJob = null
            activeReconcileJob = null
            loadedSessionOwner = null
            loadedCategoriesOwner = null
            budgetRepository.clearInMemoryState()
            categoryRepository.clearInMemoryState()
            _uiState.value = RemoteMonthlyBudgetsUiState.SessionChanged
            _categoriesState.value = RemoteBudgetCategoriesUiState.Idle
            _detailState.value = RemoteBudgetDetailUiState.Idle
            _editorDraft.value = null
            _mutationPhase.value = RemoteBudgetMutationPhase.SessionChanged(
                "Phiên đăng nhập đã thay đổi. Dữ liệu ngân sách máy chủ trước đó đã được xóa."
            )
        }
    }

    private sealed interface DraftValidation {
        data class Valid(
            val limitAmount: Long,
            val normalizedNote: String?,
            val scopeLabel: String
        ) : DraftValidation
        data class Invalid(val message: String) : DraftValidation
    }

    private fun validateDraft(draft: RemoteBudgetDraft): DraftValidation {
        val strictMonth = parseStrictBudgetYearMonth(draft.month.toString())
            ?: return DraftValidation.Invalid("Tháng ngân sách không hợp lệ.")

        val rawLimit = draft.limitInput.trim()
        if (rawLimit.isEmpty()) {
            return DraftValidation.Invalid("Vui lòng nhập hạn mức ngân sách (VND).")
        }
        if (rawLimit.any { !it.isDigit() }) {
            return DraftValidation.Invalid(
                if (rawLimit.contains('.') || rawLimit.contains(',')) {
                    "Hạn mức ngân sách phải là số nguyên VND, không chứa phần thập phân."
                } else {
                    "Hạn mức ngân sách chỉ được nhập chữ số nguyên dương (VND)."
                }
            )
        }
        val parsedDecimal = runCatching { BigDecimal(rawLimit) }.getOrNull()
            ?: return DraftValidation.Invalid("Hạn mức ngân sách không hợp lệ.")
        if (parsedDecimal < BigDecimal.ONE || parsedDecimal > BigDecimal.valueOf(MAX_MONTHLY_BUDGET_VND)) {
            return DraftValidation.Invalid(
                "Hạn mức ngân sách phải từ 1đ đến 999.999.999.999.999đ."
            )
        }
        val limitAmount = parsedDecimal.longValueExact()

        val normalizedNote = normalizeBudgetNote(draft.noteInput)
        if (normalizedNote != null && normalizedNote.length > MAX_MONTHLY_BUDGET_NOTE_LENGTH) {
            return DraftValidation.Invalid("Ghi chú không được vượt quá 500 ký tự.")
        }

        val scopeLabel: String = when (draft.mode) {
            BudgetEditorMode.CREATE_OVERALL -> {
                val loaded = (_uiState.value as? RemoteMonthlyBudgetsUiState.Loaded)
                    ?.takeIf { it.month == strictMonth }
                if (loaded != null &&
                    (loaded.summary?.overallBudget != null ||
                        loaded.budgets.any { it.scope == RemoteBudgetScope.OVERALL })
                ) {
                    return DraftValidation.Invalid(
                        "Tháng ${strictMonth.monthValue}/${strictMonth.year} đã có ngân sách tổng. Hãy chỉnh sửa ngân sách hiện có."
                    )
                }
                "Ngân sách tổng tháng ${strictMonth.monthValue}/${strictMonth.year}"
            }
            BudgetEditorMode.CREATE_CATEGORY -> {
                val catId = draft.categoryId
                if (catId == null || catId <= 0L) {
                    return DraftValidation.Invalid("Vui lòng chọn danh mục chi tiêu hợp lệ từ máy chủ.")
                }
                val categoriesLoaded = (_categoriesState.value as? RemoteBudgetCategoriesUiState.Loaded)?.categories
                    ?: return DraftValidation.Invalid("Chưa tải được danh mục máy chủ. Vui lòng tải lại.")
                val category = categoriesLoaded.firstOrNull { it.categoryId == catId }
                    ?: return DraftValidation.Invalid("Danh mục đã chọn không tồn tại trên máy chủ.")
                if (category.type != RemoteCategoryType.EXPENSE) {
                    return DraftValidation.Invalid("Chỉ hỗ trợ lập ngân sách cho danh mục chi tiêu (EXPENSE).")
                }
                if (!category.active || category.archived) {
                    return DraftValidation.Invalid("Danh mục đã lưu trữ, không thể tạo ngân sách mới.")
                }
                val loaded = (_uiState.value as? RemoteMonthlyBudgetsUiState.Loaded)
                    ?.takeIf { it.month == strictMonth }
                if (loaded != null &&
                    (loaded.budgets.any { it.categoryId == catId } ||
                        loaded.summary?.categoryBudgets?.any { it.categoryId == catId } == true)
                ) {
                    return DraftValidation.Invalid(
                        "Danh mục \"${category.name}\" đã có ngân sách trong tháng ${strictMonth.monthValue}/${strictMonth.year}."
                    )
                }
                "Danh mục ${category.name} (${strictMonth.monthValue}/${strictMonth.year})"
            }
            BudgetEditorMode.EDIT -> {
                if (draft.budgetId == null || draft.budgetId <= 0L) {
                    return DraftValidation.Invalid("Không xác định được mã ngân sách cần cập nhật.")
                }
                if (draft.categoryId == null) {
                    "Ngân sách tổng tháng ${strictMonth.monthValue}/${strictMonth.year}"
                } else {
                    "Danh mục ${draft.categoryName ?: "#${draft.categoryId}"} (${strictMonth.monthValue}/${strictMonth.year})"
                }
            }
        }

        return DraftValidation.Valid(
            limitAmount = limitAmount,
            normalizedNote = normalizedNote,
            scopeLabel = scopeLabel
        )
    }

    override fun onCleared() {
        activeMonthLoadJob?.cancel()
        activeCategoriesJob?.cancel()
        activeDetailJob?.cancel()
        activeMutationJob?.cancel()
        activeReconcileJob?.cancel()
        super.onCleared()
    }
}
