package com.moneylens.app.ui.screens.finance.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moneylens.app.data.MAX_REMOTE_CATEGORY_NAME_LENGTH
import com.moneylens.app.data.REMOTE_CATEGORY_PALETTE_HEX
import com.moneylens.app.data.RemoteCategoryMutationInput
import com.moneylens.app.data.RemoteCategoryMutationResult
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteFinanceCategory
import com.moneylens.app.data.RemoteFinanceCategoryRepository
import com.moneylens.app.data.RemoteFinanceCategoryState
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

sealed interface RemoteFinanceCategoriesUiState {
    data object Idle : RemoteFinanceCategoriesUiState
    data object Loading : RemoteFinanceCategoriesUiState
    data class Success(
        val categories: List<RemoteFinanceCategory>,
        val userEmail: String? = null
    ) : RemoteFinanceCategoriesUiState
    data object Empty : RemoteFinanceCategoriesUiState
    data object AuthenticationRequired : RemoteFinanceCategoriesUiState
    data object Forbidden : RemoteFinanceCategoriesUiState
    data object NotFound : RemoteFinanceCategoriesUiState
    data class ValidationError(val message: String? = null) : RemoteFinanceCategoriesUiState
    data class ServerError(val statusCode: Int) : RemoteFinanceCategoriesUiState
    data object NetworkError : RemoteFinanceCategoriesUiState
    data object InvalidResponse : RemoteFinanceCategoriesUiState
}

enum class RemoteCategoryEditorMode {
    CREATE,
    EDIT
}

enum class RemoteCategoryMutationAction {
    CREATE,
    UPDATE,
    ARCHIVE,
    RESTORE
}

data class RemoteCategoryDraft(
    val mode: RemoteCategoryEditorMode,
    val categoryId: Long? = null,
    val name: String = "",
    val type: RemoteCategoryType = RemoteCategoryType.EXPENSE,
    val iconKey: String = "food",
    val colorHex: String = REMOTE_CATEGORY_PALETTE_HEX.first(),
    val defaultCategory: Boolean = false,
    val isArchived: Boolean = false
)

data class RemoteCategoryArchivePrompt(
    val category: RemoteFinanceCategory,
    val targetArchived: Boolean
)

sealed interface RemoteCategoryMutationPhase {
    data object Idle : RemoteCategoryMutationPhase
    data class ValidationError(val message: String) : RemoteCategoryMutationPhase
    data class Submitting(val action: RemoteCategoryMutationAction) : RemoteCategoryMutationPhase
    data class Success(
        val action: RemoteCategoryMutationAction,
        val message: String,
        val category: RemoteFinanceCategory? = null
    ) : RemoteCategoryMutationPhase
    data class Rejected(
        val action: RemoteCategoryMutationAction,
        val statusCode: Int? = null,
        val message: String
    ) : RemoteCategoryMutationPhase
    data object NetworkError : RemoteCategoryMutationPhase
    data class SessionChanged(val message: String) : RemoteCategoryMutationPhase
}

/**
 * ViewModel for authenticated remote Finance Categories CRUD (/api/v1/finance/categories).
 * - Never writes to FinanceStore or TransactionStore.
 * - Immediately discards remote in-memory state on logout or account switch.
 * - Ignores stale responses from cancelled/superseded requests and guards against double-submit.
 */
class RemoteFinanceCategoriesViewModel(
    private val repository: RemoteFinanceCategoryRepository = RemoteFinanceCategoryRepository(),
    private val sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() },
    private val userEmailProvider: () -> String? = { AuthSessionStore.currentUser?.email },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val _uiState = MutableStateFlow<RemoteFinanceCategoriesUiState>(RemoteFinanceCategoriesUiState.Idle)
    val uiState: StateFlow<RemoteFinanceCategoriesUiState> = _uiState.asStateFlow()

    private val _editorDraft = MutableStateFlow<RemoteCategoryDraft?>(null)
    val editorDraft: StateFlow<RemoteCategoryDraft?> = _editorDraft.asStateFlow()

    private val _pendingArchive = MutableStateFlow<RemoteCategoryArchivePrompt?>(null)
    val pendingArchive: StateFlow<RemoteCategoryArchivePrompt?> = _pendingArchive.asStateFlow()

    private val _mutationPhase = MutableStateFlow<RemoteCategoryMutationPhase>(RemoteCategoryMutationPhase.Idle)
    val mutationPhase: StateFlow<RemoteCategoryMutationPhase> = _mutationPhase.asStateFlow()

    private val mutationLock = Any()
    private var loadedSessionOwner: AuthSessionSnapshot? = null
    private var activeLoadSession: AuthSessionSnapshot? = null
    private var activeLoadJob: Job? = null
    private var activeMutationJob: Job? = null
    private var sessionRevision = 0L
    private var loadRequestToken = 0L

    fun checkSessionAndLoad(forceRefresh: Boolean = false) {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }

        if (loadedSessionOwner != null && loadedSessionOwner?.sameLogin(currentSession) != true) {
            clearForSessionSwitch()
        } else if (loadedSessionOwner?.sameLogin(currentSession) != true) {
            loadedSessionOwner = null
            if (activeLoadJob?.isActive != true || activeLoadSession?.sameLogin(currentSession) != true) {
                _uiState.value = RemoteFinanceCategoriesUiState.Idle
            }
        }

        if (!forceRefresh) {
            val currentUi = _uiState.value
            if ((currentUi is RemoteFinanceCategoriesUiState.Success ||
                    currentUi is RemoteFinanceCategoriesUiState.Empty) &&
                loadedSessionOwner?.sameLogin(currentSession) == true
            ) {
                return
            }
            if (activeLoadJob?.isActive == true &&
                activeLoadSession?.sameLogin(currentSession) == true
            ) {
                return
            }
        }

        loadCategories(currentSession)
    }

    fun refresh() {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (loadedSessionOwner != null && loadedSessionOwner?.sameLogin(currentSession) != true) {
            clearForSessionSwitch()
        }
        loadCategories(currentSession)
    }

    fun retry() = refresh()

    fun openCreateEditor(initialType: RemoteCategoryType = RemoteCategoryType.EXPENSE) {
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
            if (_mutationPhase.value is RemoteCategoryMutationPhase.Submitting) return
            _pendingArchive.value = null
            _mutationPhase.value = RemoteCategoryMutationPhase.Idle
            _editorDraft.value = RemoteCategoryDraft(
                mode = RemoteCategoryEditorMode.CREATE,
                categoryId = null,
                name = "",
                type = initialType,
                iconKey = if (initialType == RemoteCategoryType.EXPENSE) "food" else "wallet",
                colorHex = REMOTE_CATEGORY_PALETTE_HEX.first(),
                defaultCategory = false,
                isArchived = false
            )
        }
    }

    fun openEditEditor(category: RemoteFinanceCategory) {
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
            if (_mutationPhase.value is RemoteCategoryMutationPhase.Submitting) return
            if (category.systemCategory) {
                _mutationPhase.value = RemoteCategoryMutationPhase.Rejected(
                    action = RemoteCategoryMutationAction.UPDATE,
                    statusCode = 403,
                    message = "Danh mục hệ thống không thể chỉnh sửa hoặc lưu trữ."
                )
                return
            }
            _pendingArchive.value = null
            _mutationPhase.value = RemoteCategoryMutationPhase.Idle
            val fallbackHex = REMOTE_CATEGORY_PALETTE_HEX[
                (category.categoryId % REMOTE_CATEGORY_PALETTE_HEX.size)
                    .toInt()
                    .coerceIn(0, REMOTE_CATEGORY_PALETTE_HEX.lastIndex)
            ]
            _editorDraft.value = RemoteCategoryDraft(
                mode = RemoteCategoryEditorMode.EDIT,
                categoryId = category.categoryId,
                name = category.name,
                type = category.type,
                iconKey = category.iconKey?.takeIf { it.isNotBlank() } ?: "other",
                colorHex = category.colorHex?.takeIf { it.isNotBlank() } ?: fallbackHex,
                defaultCategory = category.defaultCategory && category.type == RemoteCategoryType.EXPENSE && !category.archived,
                isArchived = category.archived
            )
        }
    }

    fun closeEditor() {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteCategoryMutationPhase.Submitting) return
            _editorDraft.value = null
            if (_mutationPhase.value is RemoteCategoryMutationPhase.ValidationError ||
                _mutationPhase.value is RemoteCategoryMutationPhase.Rejected ||
                _mutationPhase.value is RemoteCategoryMutationPhase.NetworkError
            ) {
                _mutationPhase.value = RemoteCategoryMutationPhase.Idle
            }
        }
    }

    fun updateDraftName(name: String) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteCategoryMutationPhase.Submitting) return
            val current = _editorDraft.value ?: return
            _editorDraft.value = current.copy(name = name)
            clearDraftInlineError()
        }
    }

    fun updateDraftType(type: RemoteCategoryType) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteCategoryMutationPhase.Submitting) return
            val current = _editorDraft.value ?: return
            _editorDraft.value = current.copy(
                type = type,
                defaultCategory = if (type == RemoteCategoryType.EXPENSE && !current.isArchived) {
                    current.defaultCategory
                } else {
                    false
                }
            )
            clearDraftInlineError()
        }
    }

    fun updateDraftIcon(iconKey: String) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteCategoryMutationPhase.Submitting) return
            val current = _editorDraft.value ?: return
            _editorDraft.value = current.copy(iconKey = iconKey)
            clearDraftInlineError()
        }
    }

    fun updateDraftColor(colorHex: String) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteCategoryMutationPhase.Submitting) return
            val current = _editorDraft.value ?: return
            _editorDraft.value = current.copy(colorHex = colorHex.uppercase(Locale.ROOT))
            clearDraftInlineError()
        }
    }

    fun updateDraftDefault(makeDefault: Boolean) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteCategoryMutationPhase.Submitting) return
            val current = _editorDraft.value ?: return
            if (current.type != RemoteCategoryType.EXPENSE || current.isArchived) {
                _editorDraft.value = current.copy(defaultCategory = false)
                return
            }
            _editorDraft.value = current.copy(defaultCategory = makeDefault)
            clearDraftInlineError()
        }
    }

    fun submitEditor() {
        val currentSession: AuthSessionSnapshot
        val draft: RemoteCategoryDraft
        val action: RemoteCategoryMutationAction
        val input: RemoteCategoryMutationInput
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
            if (_mutationPhase.value is RemoteCategoryMutationPhase.Submitting) return
            draft = _editorDraft.value ?: return

            val cleanName = draft.name.trim()
            if (cleanName.isEmpty()) {
                _mutationPhase.value = RemoteCategoryMutationPhase.ValidationError(
                    "Tên danh mục không được để trống."
                )
                return
            }
            if (cleanName.length > MAX_REMOTE_CATEGORY_NAME_LENGTH) {
                _mutationPhase.value = RemoteCategoryMutationPhase.ValidationError(
                    "Tên danh mục không được vượt quá $MAX_REMOTE_CATEGORY_NAME_LENGTH ký tự."
                )
                return
            }
            val cleanColor = draft.colorHex.trim().uppercase(Locale.ROOT)
            if (!Regex("^#[0-9A-Fa-f]{6}$").matches(cleanColor)) {
                _mutationPhase.value = RemoteCategoryMutationPhase.ValidationError(
                    "Mã màu danh mục phải theo định dạng #RRGGBB."
                )
                return
            }
            if (draft.defaultCategory && draft.type != RemoteCategoryType.EXPENSE) {
                _mutationPhase.value = RemoteCategoryMutationPhase.ValidationError(
                    "Chỉ danh mục chi tiêu mới có thể đặt làm mặc định."
                )
                return
            }
            if (draft.isArchived && draft.defaultCategory) {
                _mutationPhase.value = RemoteCategoryMutationPhase.ValidationError(
                    "Danh mục đã lưu trữ không thể đặt làm mặc định."
                )
                return
            }

            action = if (draft.mode == RemoteCategoryEditorMode.CREATE) {
                RemoteCategoryMutationAction.CREATE
            } else {
                RemoteCategoryMutationAction.UPDATE
            }
            input = RemoteCategoryMutationInput(
                type = draft.type,
                name = cleanName,
                iconKey = draft.iconKey.trim().takeIf { it.isNotEmpty() },
                colorHex = cleanColor,
                defaultCategory = draft.defaultCategory
            )
            currentSession = session
            loadedSessionOwner = session
            capturedRevision = sessionRevision
            _mutationPhase.value = RemoteCategoryMutationPhase.Submitting(action)
        }

        activeMutationJob = viewModelScope.launch(dispatcher) {
            val result = if (action == RemoteCategoryMutationAction.CREATE) {
                repository.createCategory(input, boundSession = currentSession)
            } else {
                val categoryId = draft.categoryId ?: 0L
                repository.updateCategory(categoryId, input, boundSession = currentSession)
            }
            handleMutationOutcome(
                action = action,
                capturedSession = currentSession,
                capturedRevision = capturedRevision,
                result = result,
                closeEditorOnSuccess = true
            )
        }
    }

    fun requestArchiveToggle(category: RemoteFinanceCategory) {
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
            if (_mutationPhase.value is RemoteCategoryMutationPhase.Submitting) return
            if (category.systemCategory) {
                _mutationPhase.value = RemoteCategoryMutationPhase.Rejected(
                    action = if (category.archived) RemoteCategoryMutationAction.RESTORE else RemoteCategoryMutationAction.ARCHIVE,
                    statusCode = 403,
                    message = "Danh mục hệ thống không thể lưu trữ hoặc khôi phục."
                )
                return
            }
            _pendingArchive.value = RemoteCategoryArchivePrompt(
                category = category,
                targetArchived = !category.archived
            )
        }
    }

    fun dismissArchivePrompt() {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteCategoryMutationPhase.Submitting) return
            _pendingArchive.value = null
        }
    }

    fun confirmArchiveToggle() {
        val currentSession: AuthSessionSnapshot
        val prompt: RemoteCategoryArchivePrompt
        val action: RemoteCategoryMutationAction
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
            if (_mutationPhase.value is RemoteCategoryMutationPhase.Submitting) return
            prompt = _pendingArchive.value ?: return
            action = if (prompt.targetArchived) {
                RemoteCategoryMutationAction.ARCHIVE
            } else {
                RemoteCategoryMutationAction.RESTORE
            }
            currentSession = session
            loadedSessionOwner = session
            capturedRevision = sessionRevision
            _mutationPhase.value = RemoteCategoryMutationPhase.Submitting(action)
        }

        activeMutationJob = viewModelScope.launch(dispatcher) {
            val result = repository.archiveCategory(
                categoryId = prompt.category.categoryId,
                archived = prompt.targetArchived,
                boundSession = currentSession
            )
            handleMutationOutcome(
                action = action,
                capturedSession = currentSession,
                capturedRevision = capturedRevision,
                result = result,
                closeEditorOnSuccess = true
            )
        }
    }

    fun clearMutationFeedback() {
        synchronized(mutationLock) {
            if (_mutationPhase.value !is RemoteCategoryMutationPhase.Submitting) {
                _mutationPhase.value = RemoteCategoryMutationPhase.Idle
            }
        }
    }

    fun clearForLogout() {
        synchronized(mutationLock) {
            sessionRevision++
            loadRequestToken++
            activeLoadJob?.cancel()
            activeMutationJob?.cancel()
            activeLoadJob = null
            activeMutationJob = null
            activeLoadSession = null
            loadedSessionOwner = null
            _editorDraft.value = null
            _pendingArchive.value = null
            _mutationPhase.value = RemoteCategoryMutationPhase.Idle
            repository.clearInMemoryState()
            _uiState.value = RemoteFinanceCategoriesUiState.AuthenticationRequired
        }
    }

    private fun clearForSessionSwitch() {
        synchronized(mutationLock) {
            sessionRevision++
            loadRequestToken++
            activeLoadJob?.cancel()
            activeMutationJob?.cancel()
            activeLoadJob = null
            activeMutationJob = null
            activeLoadSession = null
            loadedSessionOwner = null
            _editorDraft.value = null
            _pendingArchive.value = null
            _mutationPhase.value = RemoteCategoryMutationPhase.SessionChanged(
                "Phiên đăng nhập đã thay đổi. Dữ liệu danh mục trước đó đã được xóa."
            )
            repository.clearInMemoryState()
            _uiState.value = RemoteFinanceCategoriesUiState.Idle
        }
    }

    private fun clearDraftInlineError() {
        if (_mutationPhase.value is RemoteCategoryMutationPhase.ValidationError ||
            _mutationPhase.value is RemoteCategoryMutationPhase.Rejected ||
            _mutationPhase.value is RemoteCategoryMutationPhase.NetworkError
        ) {
            _mutationPhase.value = RemoteCategoryMutationPhase.Idle
        }
    }

    private suspend fun handleMutationOutcome(
        action: RemoteCategoryMutationAction,
        capturedSession: AuthSessionSnapshot,
        capturedRevision: Long,
        result: RemoteCategoryMutationResult<RemoteFinanceCategory>,
        closeEditorOnSuccess: Boolean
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
            is RemoteCategoryMutationResult.Success -> {
                _pendingArchive.value = null
                if (closeEditorOnSuccess) {
                    _editorDraft.value = null
                }
                val category = result.data
                val msg = when (action) {
                    RemoteCategoryMutationAction.CREATE -> "Đã tạo danh mục \"${category.name}\"."
                    RemoteCategoryMutationAction.UPDATE -> "Đã cập nhật danh mục \"${category.name}\"."
                    RemoteCategoryMutationAction.ARCHIVE -> "Đã lưu trữ danh mục \"${category.name}\"."
                    RemoteCategoryMutationAction.RESTORE -> "Đã khôi phục danh mục \"${category.name}\"."
                }
                _mutationPhase.value = RemoteCategoryMutationPhase.Success(
                    action = action,
                    message = msg,
                    category = category
                )
                reloadCategoriesSync(activeSession, capturedRevision)
            }
            RemoteCategoryMutationResult.AuthenticationRequired -> {
                _pendingArchive.value = null
                _mutationPhase.value = RemoteCategoryMutationPhase.Rejected(
                    action = action,
                    statusCode = 401,
                    message = "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại."
                )
            }
            RemoteCategoryMutationResult.SessionChanged -> {
                clearForSessionSwitch()
            }
            is RemoteCategoryMutationResult.Forbidden -> {
                _pendingArchive.value = null
                _mutationPhase.value = RemoteCategoryMutationPhase.Rejected(
                    action = action,
                    statusCode = 403,
                    message = localizeCategoryServerMessage(result.message)
                        ?: "Danh mục hệ thống không thể chỉnh sửa hoặc bạn không có quyền thực hiện thao tác này."
                )
            }
            RemoteCategoryMutationResult.NotFound -> {
                _pendingArchive.value = null
                _mutationPhase.value = RemoteCategoryMutationPhase.Rejected(
                    action = action,
                    statusCode = 404,
                    message = "Danh mục không còn tồn tại trên máy chủ hoặc không thuộc tài khoản hiện tại."
                )
                reloadCategoriesSync(activeSession, capturedRevision)
            }
            is RemoteCategoryMutationResult.ValidationError -> {
                _pendingArchive.value = null
                _mutationPhase.value = RemoteCategoryMutationPhase.ValidationError(
                    localizeCategoryServerMessage(result.message)
                        ?: "Thông tin danh mục không hợp lệ."
                )
            }
            is RemoteCategoryMutationResult.Conflict -> {
                _pendingArchive.value = null
                _mutationPhase.value = RemoteCategoryMutationPhase.Rejected(
                    action = action,
                    statusCode = 409,
                    message = localizeCategoryServerMessage(result.message)
                        ?: "Thao tác không thể thực hiện do xung đột dữ liệu trên máy chủ."
                )
                reloadCategoriesSync(activeSession, capturedRevision)
            }
            is RemoteCategoryMutationResult.RateLimited -> {
                _pendingArchive.value = null
                _mutationPhase.value = RemoteCategoryMutationPhase.Rejected(
                    action = action,
                    statusCode = 429,
                    message = result.message
                        ?: "Bạn thao tác quá nhanh (429). Vui lòng thử lại sau."
                )
            }
            is RemoteCategoryMutationResult.ServerError -> {
                _pendingArchive.value = null
                _mutationPhase.value = RemoteCategoryMutationPhase.Rejected(
                    action = action,
                    statusCode = result.statusCode,
                    message = localizeCategoryServerMessage(result.message)
                        ?: "Máy chủ gặp sự cố (${result.statusCode}). Ứng dụng không tự động gửi lại."
                )
            }
            RemoteCategoryMutationResult.NetworkError -> {
                _pendingArchive.value = null
                _mutationPhase.value = RemoteCategoryMutationPhase.NetworkError
            }
            RemoteCategoryMutationResult.InvalidResponse -> {
                _pendingArchive.value = null
                _mutationPhase.value = RemoteCategoryMutationPhase.Rejected(
                    action = action,
                    message = "Phản hồi từ máy chủ không hợp lệ. Hãy làm mới danh sách để kiểm tra."
                )
            }
        }
    }

    private fun loadCategories(session: AuthSessionSnapshot) {
        activeLoadJob?.cancel()
        activeLoadSession = session
        val requestToken = ++loadRequestToken
        val capturedRevision = sessionRevision
        activeLoadJob = viewModelScope.launch(dispatcher) {
            _uiState.value = RemoteFinanceCategoriesUiState.Loading
            val result = repository.load(type = null, includeArchived = true)

            if (requestToken != loadRequestToken || capturedRevision != sessionRevision) {
                return@launch
            }

            val activeSession = sessionProvider()
            if (activeSession == null || !activeSession.sameLogin(session)) {
                loadedSessionOwner = null
                repository.clearInMemoryState()
                _uiState.value = if (activeSession == null) {
                    RemoteFinanceCategoriesUiState.AuthenticationRequired
                } else {
                    RemoteFinanceCategoriesUiState.Idle
                }
                return@launch
            }

            applyLoadResult(activeSession, result)
        }
    }

    private suspend fun reloadCategoriesSync(
        session: AuthSessionSnapshot,
        capturedRevision: Long
    ) {
        val requestToken = ++loadRequestToken
        val result = repository.load(type = null, includeArchived = true)
        if (requestToken != loadRequestToken || capturedRevision != sessionRevision) {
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
        applyLoadResult(activeSession, result)
    }

    private fun applyLoadResult(
        activeSession: AuthSessionSnapshot,
        result: RemoteFinanceCategoryState
    ) {
        loadedSessionOwner = activeSession
        _uiState.value = when (result) {
            is RemoteFinanceCategoryState.Success -> {
                if (result.categories.isEmpty()) {
                    RemoteFinanceCategoriesUiState.Empty
                } else {
                    RemoteFinanceCategoriesUiState.Success(
                        categories = result.categories,
                        userEmail = userEmailProvider()
                    )
                }
            }
            RemoteFinanceCategoryState.AuthenticationRequired -> {
                loadedSessionOwner = null
                RemoteFinanceCategoriesUiState.AuthenticationRequired
            }
            RemoteFinanceCategoryState.Forbidden -> RemoteFinanceCategoriesUiState.Forbidden
            RemoteFinanceCategoryState.NotFound -> RemoteFinanceCategoriesUiState.NotFound
            is RemoteFinanceCategoryState.ValidationError ->
                RemoteFinanceCategoriesUiState.ValidationError(result.message)
            is RemoteFinanceCategoryState.ServerError ->
                RemoteFinanceCategoriesUiState.ServerError(result.statusCode)
            RemoteFinanceCategoryState.NetworkError -> RemoteFinanceCategoriesUiState.NetworkError
            RemoteFinanceCategoryState.InvalidResponse -> RemoteFinanceCategoriesUiState.InvalidResponse
            RemoteFinanceCategoryState.SessionChanged -> {
                loadedSessionOwner = null
                RemoteFinanceCategoriesUiState.Idle
            }
            RemoteFinanceCategoryState.Idle -> RemoteFinanceCategoriesUiState.Idle
            RemoteFinanceCategoryState.Loading -> RemoteFinanceCategoriesUiState.Loading
        }
    }

    override fun onCleared() {
        activeLoadJob?.cancel()
        activeMutationJob?.cancel()
        super.onCleared()
    }
}

private fun localizeCategoryServerMessage(raw: String?): String? {
    val msg = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val lower = msg.lowercase(Locale.ROOT)
    return when {
        lower.contains("system categories cannot be modified") ->
            "Danh mục hệ thống không thể chỉnh sửa hoặc lưu trữ."
        lower.contains("already exists") ->
            "Danh mục cùng tên và loại đã tồn tại trên máy chủ."
        lower.contains("referenced by transactions") ->
            "Danh mục đang được sử dụng bởi giao dịch; không thể đổi tên hoặc loại (chỉ có thể đổi biểu tượng, màu sắc hoặc mặc định)."
        lower.contains("at least one active category must remain") ->
            "Phải giữ ít nhất một danh mục đang hoạt động cho loại này."
        lower.contains("at least one default expense category must remain") ->
            "Phải giữ ít nhất một danh mục chi tiêu mặc định."
        lower.contains("only expense categories can be set as default") ->
            "Chỉ danh mục chi tiêu mới có thể đặt làm mặc định."
        lower.contains("archived category cannot be set as default") ->
            "Danh mục đã lưu trữ không thể đặt làm mặc định."
        else -> msg
    }
}
