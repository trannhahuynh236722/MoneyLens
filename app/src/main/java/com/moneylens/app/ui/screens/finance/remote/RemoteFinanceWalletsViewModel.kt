package com.moneylens.app.ui.screens.finance.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moneylens.app.data.MAX_REMOTE_WALLET_NAME_LENGTH
import com.moneylens.app.data.MAX_REMOTE_WALLET_OPENING_BALANCE_VND
import com.moneylens.app.data.RemoteBalanceCalculationStatus
import com.moneylens.app.data.RemoteBalanceUnavailableReason
import com.moneylens.app.data.RemoteFinanceWallet
import com.moneylens.app.data.RemoteFinanceWalletRepository
import com.moneylens.app.data.RemoteFinanceWalletState
import com.moneylens.app.data.RemoteWalletBalance
import com.moneylens.app.data.RemoteWalletBalancesSummary
import com.moneylens.app.data.RemoteWalletDetailResult
import com.moneylens.app.data.RemoteWalletKind
import com.moneylens.app.data.RemoteWalletMutationInput
import com.moneylens.app.data.RemoteWalletMutationResult
import com.moneylens.app.data.RemoteWalletWithBalance
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.newCanonicalWalletClientUuid
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

sealed interface RemoteFinanceWalletsUiState {
    data object Idle : RemoteFinanceWalletsUiState
    data object Loading : RemoteFinanceWalletsUiState
    data class Success(
        val items: List<RemoteWalletWithBalance>,
        val summary: RemoteWalletBalancesSummary,
        val userEmail: String? = null
    ) : RemoteFinanceWalletsUiState
    data class BalancesUnavailable(
        val wallets: List<RemoteFinanceWallet>,
        val reason: RemoteBalanceUnavailableReason,
        val userEmail: String? = null
    ) : RemoteFinanceWalletsUiState
    data class Empty(val userEmail: String? = null) : RemoteFinanceWalletsUiState
    data object AuthenticationRequired : RemoteFinanceWalletsUiState
    data object Forbidden : RemoteFinanceWalletsUiState
    data object NotFound : RemoteFinanceWalletsUiState
    data class ValidationError(val message: String? = null) : RemoteFinanceWalletsUiState
    data object Conflict : RemoteFinanceWalletsUiState
    data class ServerError(val statusCode: Int) : RemoteFinanceWalletsUiState
    data object NetworkError : RemoteFinanceWalletsUiState
    data object InvalidResponse : RemoteFinanceWalletsUiState
}

enum class RemoteWalletEditorMode {
    CREATE,
    EDIT
}

enum class RemoteWalletMutationAction {
    CREATE,
    UPDATE,
    ARCHIVE,
    RESTORE,
    SET_DEFAULT
}

data class RemoteWalletDraft(
    val mode: RemoteWalletEditorMode,
    val walletId: Long? = null,
    val name: String = "",
    val kind: RemoteWalletKind = RemoteWalletKind.CASH,
    val openingBalanceInput: String = "0",
    val iconKey: String = "wallet",
    val defaultWallet: Boolean = false,
    val isArchived: Boolean = false,
    val clientUuid: String? = null,
    val serverCurrentBalance: Long? = null,
    val serverBalanceStatus: RemoteBalanceCalculationStatus? = null
)

data class RemoteWalletArchivePrompt(
    val wallet: RemoteFinanceWallet,
    val targetArchived: Boolean
)

sealed interface RemoteWalletDetailUiState {
    data object Idle : RemoteWalletDetailUiState
    data class Loading(
        val walletId: Long,
        val preview: RemoteWalletWithBalance? = null
    ) : RemoteWalletDetailUiState
    data class Loaded(val item: RemoteWalletWithBalance) : RemoteWalletDetailUiState
    data class BalancesUnavailable(
        val wallet: RemoteFinanceWallet,
        val reason: RemoteBalanceUnavailableReason
    ) : RemoteWalletDetailUiState
    data object AuthenticationRequired : RemoteWalletDetailUiState
    data object Forbidden : RemoteWalletDetailUiState
    data object NotFound : RemoteWalletDetailUiState
    data class NetworkError(val walletId: Long) : RemoteWalletDetailUiState
    data class ServerError(val statusCode: Int, val walletId: Long) : RemoteWalletDetailUiState
    data class InvalidResponse(val walletId: Long) : RemoteWalletDetailUiState
}

sealed interface RemoteWalletMutationPhase {
    data object Idle : RemoteWalletMutationPhase
    data class ValidationError(val message: String) : RemoteWalletMutationPhase
    data class Submitting(val action: RemoteWalletMutationAction) : RemoteWalletMutationPhase
    data class Success(
        val action: RemoteWalletMutationAction,
        val message: String,
        val wallet: RemoteFinanceWallet? = null,
        val listRefreshFailed: Boolean = false
    ) : RemoteWalletMutationPhase
    data class Rejected(
        val action: RemoteWalletMutationAction,
        val statusCode: Int? = null,
        val message: String
    ) : RemoteWalletMutationPhase
    data class NetworkError(
        val action: RemoteWalletMutationAction,
        val message: String
    ) : RemoteWalletMutationPhase
    data class SessionChanged(val message: String) : RemoteWalletMutationPhase
}

/**
 * ViewModel for authenticated remote Finance Wallets CRUD & Balances (/api/v1/finance/wallets).
 * - Never writes to FinanceStore or TransactionStore.
 * - Preserves Backend-computed balances (never lets user edit current balance directly, never fakes 0đ).
 * - Immediately clears in-memory remote state on logout or account switch.
 * - Guards against double-submit and discards stale responses from superseded/cancelled requests.
 */
class RemoteFinanceWalletsViewModel(
    private val repository: RemoteFinanceWalletRepository = RemoteFinanceWalletRepository(),
    private val sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() },
    private val userEmailProvider: () -> String? = { AuthSessionStore.currentUser?.email },
    private val uuidGenerator: () -> String = ::newCanonicalWalletClientUuid,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private data class CreateAttemptSignature(
        val name: String,
        val kind: RemoteWalletKind,
        val openingBalanceInput: String,
        val iconKey: String
    )

    private val _uiState = MutableStateFlow<RemoteFinanceWalletsUiState>(RemoteFinanceWalletsUiState.Idle)
    val uiState: StateFlow<RemoteFinanceWalletsUiState> = _uiState.asStateFlow()

    private val _detailState = MutableStateFlow<RemoteWalletDetailUiState>(RemoteWalletDetailUiState.Idle)
    val detailState: StateFlow<RemoteWalletDetailUiState> = _detailState.asStateFlow()

    private val _editorDraft = MutableStateFlow<RemoteWalletDraft?>(null)
    val editorDraft: StateFlow<RemoteWalletDraft?> = _editorDraft.asStateFlow()

    private val _pendingArchive = MutableStateFlow<RemoteWalletArchivePrompt?>(null)
    val pendingArchive: StateFlow<RemoteWalletArchivePrompt?> = _pendingArchive.asStateFlow()

    private val _mutationPhase = MutableStateFlow<RemoteWalletMutationPhase>(RemoteWalletMutationPhase.Idle)
    val mutationPhase: StateFlow<RemoteWalletMutationPhase> = _mutationPhase.asStateFlow()

    private val mutationLock = Any()
    private var loadedSessionOwner: AuthSessionSnapshot? = null
    private var loadedInvalidationVersion: Long = -1L
    private var isSelfMutating: Boolean = false
    private var activeLoadSession: AuthSessionSnapshot? = null
    private var activeLoadJob: Job? = null
    private var activeDetailJob: Job? = null
    private var activeMutationJob: Job? = null
    private var sessionRevision = 0L
    private var loadRequestToken = 0L
    private var detailRequestToken = 0L
    private var lastAttemptCreateSignature: CreateAttemptSignature? = null

    init {
        viewModelScope.launch(dispatcher) {
            RemoteFinanceWalletRepository.globalBalanceInvalidationEvents.collect { event ->
                val currentSession = sessionProvider()
                val shouldRefresh = synchronized(mutationLock) {
                    !isSelfMutating &&
                        currentSession != null &&
                        event.version > loadedInvalidationVersion &&
                        (event.ownerLoginId == null || event.ownerLoginId == currentSession.loginId) &&
                        (loadedSessionOwner?.sameLogin(currentSession) == true ||
                            _uiState.value is RemoteFinanceWalletsUiState.Success ||
                            _uiState.value is RemoteFinanceWalletsUiState.BalancesUnavailable ||
                            _uiState.value is RemoteFinanceWalletsUiState.Empty)
                }
                if (shouldRefresh) {
                    refresh()
                }
            }
        }
    }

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
            loadedInvalidationVersion = -1L
            if (activeLoadJob?.isActive != true || activeLoadSession?.sameLogin(currentSession) != true) {
                _uiState.value = RemoteFinanceWalletsUiState.Idle
            }
        }

        val currentInvalidationVersion = RemoteFinanceWalletRepository.currentInvalidationVersion()
        if (!forceRefresh && loadedInvalidationVersion == currentInvalidationVersion) {
            val currentUi = _uiState.value
            if ((currentUi is RemoteFinanceWalletsUiState.Success ||
                    currentUi is RemoteFinanceWalletsUiState.BalancesUnavailable ||
                    currentUi is RemoteFinanceWalletsUiState.Empty) &&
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

        loadWallets(currentSession)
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
        loadWallets(currentSession)
    }

    fun retry() = refresh()

    fun openWalletDetail(walletId: Long) {
        val currentSession: AuthSessionSnapshot
        val preview: RemoteWalletWithBalance?
        val requestToken: Long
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
            if (walletId <= 0L) {
                _detailState.value = RemoteWalletDetailUiState.NotFound
                return
            }
            currentSession = session
            loadedSessionOwner = session
            preview = (_uiState.value as? RemoteFinanceWalletsUiState.Success)
                ?.items
                ?.find { it.metadata.walletId == walletId }
            activeDetailJob?.cancel()
            requestToken = ++detailRequestToken
            capturedRevision = sessionRevision
            _detailState.value = RemoteWalletDetailUiState.Loading(walletId = walletId, preview = preview)
        }

        loadWalletDetailInternal(
            walletId = walletId,
            session = currentSession,
            requestToken = requestToken,
            capturedRevision = capturedRevision
        )
    }

    fun refreshWalletDetail(walletId: Long) = openWalletDetail(walletId)

    fun closeWalletDetail() {
        synchronized(mutationLock) {
            detailRequestToken++
            activeDetailJob?.cancel()
            activeDetailJob = null
            _detailState.value = RemoteWalletDetailUiState.Idle
        }
    }

    fun openCreateEditor() {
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
            if (_mutationPhase.value is RemoteWalletMutationPhase.Submitting) return
            _pendingArchive.value = null
            _mutationPhase.value = RemoteWalletMutationPhase.Idle
            lastAttemptCreateSignature = null
            _editorDraft.value = RemoteWalletDraft(
                mode = RemoteWalletEditorMode.CREATE,
                walletId = null,
                name = "",
                kind = RemoteWalletKind.CASH,
                openingBalanceInput = "0",
                iconKey = "wallet",
                defaultWallet = false,
                isArchived = false,
                clientUuid = uuidGenerator(),
                serverCurrentBalance = null,
                serverBalanceStatus = null
            )
        }
    }

    fun openEditEditor(wallet: RemoteFinanceWallet, balance: RemoteWalletBalance? = null) {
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
            if (_mutationPhase.value is RemoteWalletMutationPhase.Submitting) return
            _pendingArchive.value = null
            _mutationPhase.value = RemoteWalletMutationPhase.Idle
            lastAttemptCreateSignature = null

            val resolvedBalance = balance ?: (_uiState.value as? RemoteFinanceWalletsUiState.Success)
                ?.items
                ?.find { it.metadata.walletId == wallet.walletId }
                ?.balance

            _editorDraft.value = RemoteWalletDraft(
                mode = RemoteWalletEditorMode.EDIT,
                walletId = wallet.walletId,
                name = wallet.name,
                kind = wallet.kind,
                openingBalanceInput = wallet.openingBalance.toString(),
                iconKey = wallet.iconKey?.takeIf { it.isNotBlank() } ?: "wallet",
                defaultWallet = wallet.defaultWallet && !wallet.archived,
                isArchived = wallet.archived,
                clientUuid = null,
                serverCurrentBalance = resolvedBalance?.currentBalance,
                serverBalanceStatus = resolvedBalance?.calculationStatus
            )
        }
    }

    fun openEditEditor(item: RemoteWalletWithBalance) {
        openEditEditor(item.metadata, item.balance)
    }

    fun closeEditor() {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteWalletMutationPhase.Submitting) return
            _editorDraft.value = null
            lastAttemptCreateSignature = null
            if (_mutationPhase.value is RemoteWalletMutationPhase.ValidationError ||
                _mutationPhase.value is RemoteWalletMutationPhase.Rejected ||
                _mutationPhase.value is RemoteWalletMutationPhase.NetworkError
            ) {
                _mutationPhase.value = RemoteWalletMutationPhase.Idle
            }
        }
    }

    fun updateDraftName(name: String) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteWalletMutationPhase.Submitting) return
            val current = _editorDraft.value ?: return
            val clamped = if (name.length <= MAX_REMOTE_WALLET_NAME_LENGTH) {
                name
            } else {
                name.take(MAX_REMOTE_WALLET_NAME_LENGTH)
            }
            _editorDraft.value = maybeRotateCreateClientUuid(current.copy(name = clamped))
            clearDraftInlineError()
        }
    }

    fun updateDraftKind(kind: RemoteWalletKind) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteWalletMutationPhase.Submitting) return
            val current = _editorDraft.value ?: return
            _editorDraft.value = maybeRotateCreateClientUuid(current.copy(kind = kind))
            clearDraftInlineError()
        }
    }

    fun updateDraftOpeningBalance(input: String) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteWalletMutationPhase.Submitting) return
            val current = _editorDraft.value ?: return
            val digitsOnly = input.filter { it.isDigit() }.take(15)
            _editorDraft.value = maybeRotateCreateClientUuid(current.copy(openingBalanceInput = digitsOnly))
            clearDraftInlineError()
        }
    }

    fun updateDraftIcon(iconKey: String) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteWalletMutationPhase.Submitting) return
            val current = _editorDraft.value ?: return
            _editorDraft.value = maybeRotateCreateClientUuid(current.copy(iconKey = iconKey))
            clearDraftInlineError()
        }
    }

    fun updateDraftDefault(makeDefault: Boolean) {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteWalletMutationPhase.Submitting) return
            val current = _editorDraft.value ?: return
            _editorDraft.value = current.copy(
                defaultWallet = if (current.isArchived) false else makeDefault
            )
            clearDraftInlineError()
        }
    }

    private fun maybeRotateCreateClientUuid(updated: RemoteWalletDraft): RemoteWalletDraft {
        if (updated.mode != RemoteWalletEditorMode.CREATE) return updated
        val prior = lastAttemptCreateSignature ?: return updated
        val currentSig = CreateAttemptSignature(
            name = updated.name.trim(),
            kind = updated.kind,
            openingBalanceInput = updated.openingBalanceInput.trim(),
            iconKey = updated.iconKey.trim()
        )
        return if (currentSig != prior) {
            lastAttemptCreateSignature = null
            updated.copy(clientUuid = uuidGenerator())
        } else {
            updated
        }
    }

    fun submitEditor() {
        val currentSession: AuthSessionSnapshot
        val draft: RemoteWalletDraft
        val action: RemoteWalletMutationAction
        val input: RemoteWalletMutationInput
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
            if (_mutationPhase.value is RemoteWalletMutationPhase.Submitting) return
            draft = _editorDraft.value ?: return

            val cleanName = draft.name.trim()
            if (cleanName.isEmpty()) {
                _mutationPhase.value = RemoteWalletMutationPhase.ValidationError(
                    "Tên ví không được để trống."
                )
                return
            }
            if (cleanName.length > MAX_REMOTE_WALLET_NAME_LENGTH) {
                _mutationPhase.value = RemoteWalletMutationPhase.ValidationError(
                    "Tên ví không được vượt quá $MAX_REMOTE_WALLET_NAME_LENGTH ký tự."
                )
                return
            }

            val rawOpening = draft.openingBalanceInput.trim()
            if (rawOpening.isEmpty()) {
                _mutationPhase.value = RemoteWalletMutationPhase.ValidationError(
                    "Vui lòng nhập số dư ban đầu hợp lệ (0 hoặc số nguyên dương)."
                )
                return
            }
            val openingBalance = rawOpening.toLongOrNull()
            if (openingBalance == null ||
                openingBalance < 0L ||
                openingBalance > MAX_REMOTE_WALLET_OPENING_BALANCE_VND
            ) {
                _mutationPhase.value = RemoteWalletMutationPhase.ValidationError(
                    "Số dư ban đầu phải là số nguyên VND từ 0 đến 999.999.999.999.999."
                )
                return
            }

            if (draft.isArchived && draft.defaultWallet) {
                _mutationPhase.value = RemoteWalletMutationPhase.ValidationError(
                    "Ví đã lưu trữ không thể đặt làm ví mặc định."
                )
                return
            }

            action = if (draft.mode == RemoteWalletEditorMode.CREATE) {
                RemoteWalletMutationAction.CREATE
            } else {
                RemoteWalletMutationAction.UPDATE
            }
            val cleanIcon = draft.iconKey.trim().takeIf { it.isNotEmpty() } ?: "wallet"
            val effectiveClientUuid = if (action == RemoteWalletMutationAction.CREATE) {
                val uuid = draft.clientUuid ?: uuidGenerator()
                if (draft.clientUuid == null) {
                    _editorDraft.value = draft.copy(clientUuid = uuid)
                }
                lastAttemptCreateSignature = CreateAttemptSignature(
                    name = cleanName,
                    kind = draft.kind,
                    openingBalanceInput = rawOpening,
                    iconKey = cleanIcon
                )
                uuid
            } else {
                null
            }

            input = RemoteWalletMutationInput(
                name = cleanName,
                kind = draft.kind,
                openingBalance = openingBalance,
                iconKey = cleanIcon,
                defaultWallet = draft.defaultWallet,
                clientUuid = effectiveClientUuid
            )
            currentSession = session
            loadedSessionOwner = session
            capturedRevision = sessionRevision
            isSelfMutating = true
            _mutationPhase.value = RemoteWalletMutationPhase.Submitting(action)
        }

        activeMutationJob = viewModelScope.launch(dispatcher) {
            val result = if (action == RemoteWalletMutationAction.CREATE) {
                repository.createWallet(input, boundSession = currentSession)
            } else {
                val walletId = draft.walletId ?: 0L
                repository.updateWallet(walletId, input, boundSession = currentSession)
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

    fun requestArchiveToggle(wallet: RemoteFinanceWallet) {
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
            if (_mutationPhase.value is RemoteWalletMutationPhase.Submitting) return
            _pendingArchive.value = RemoteWalletArchivePrompt(
                wallet = wallet,
                targetArchived = !wallet.archived
            )
        }
    }

    fun dismissArchivePrompt() {
        synchronized(mutationLock) {
            if (_mutationPhase.value is RemoteWalletMutationPhase.Submitting) return
            _pendingArchive.value = null
        }
    }

    fun confirmArchiveToggle() {
        val currentSession: AuthSessionSnapshot
        val prompt: RemoteWalletArchivePrompt
        val action: RemoteWalletMutationAction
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
            if (_mutationPhase.value is RemoteWalletMutationPhase.Submitting) return
            prompt = _pendingArchive.value ?: return
            action = if (prompt.targetArchived) {
                RemoteWalletMutationAction.ARCHIVE
            } else {
                RemoteWalletMutationAction.RESTORE
            }
            currentSession = session
            loadedSessionOwner = session
            capturedRevision = sessionRevision
            isSelfMutating = true
            _mutationPhase.value = RemoteWalletMutationPhase.Submitting(action)
        }

        activeMutationJob = viewModelScope.launch(dispatcher) {
            val result = repository.archiveWallet(
                walletId = prompt.wallet.walletId,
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

    fun setDefaultWallet(wallet: RemoteFinanceWallet) {
        val currentSession: AuthSessionSnapshot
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
            if (_mutationPhase.value is RemoteWalletMutationPhase.Submitting) return
            if (wallet.archived) {
                _mutationPhase.value = RemoteWalletMutationPhase.Rejected(
                    action = RemoteWalletMutationAction.SET_DEFAULT,
                    statusCode = 409,
                    message = "Ví đã lưu trữ không thể đặt làm ví mặc định."
                )
                return
            }
            currentSession = session
            loadedSessionOwner = session
            capturedRevision = sessionRevision
            isSelfMutating = true
            _mutationPhase.value = RemoteWalletMutationPhase.Submitting(RemoteWalletMutationAction.SET_DEFAULT)
        }

        activeMutationJob = viewModelScope.launch(dispatcher) {
            val result = repository.setDefaultWallet(
                walletId = wallet.walletId,
                boundSession = currentSession
            )
            handleMutationOutcome(
                action = RemoteWalletMutationAction.SET_DEFAULT,
                capturedSession = currentSession,
                capturedRevision = capturedRevision,
                result = result,
                closeEditorOnSuccess = false
            )
        }
    }

    fun clearMutationFeedback() {
        synchronized(mutationLock) {
            if (_mutationPhase.value !is RemoteWalletMutationPhase.Submitting) {
                _mutationPhase.value = RemoteWalletMutationPhase.Idle
            }
        }
    }

    fun clearForLogout() {
        synchronized(mutationLock) {
            sessionRevision++
            loadRequestToken++
            detailRequestToken++
            isSelfMutating = false
            activeLoadJob?.cancel()
            activeDetailJob?.cancel()
            activeMutationJob?.cancel()
            activeLoadJob = null
            activeDetailJob = null
            activeMutationJob = null
            activeLoadSession = null
            loadedSessionOwner = null
            loadedInvalidationVersion = -1L
            lastAttemptCreateSignature = null
            _detailState.value = RemoteWalletDetailUiState.Idle
            _editorDraft.value = null
            _pendingArchive.value = null
            _mutationPhase.value = RemoteWalletMutationPhase.Idle
            repository.clearInMemoryState()
            _uiState.value = RemoteFinanceWalletsUiState.AuthenticationRequired
        }
    }

    private fun clearForSessionSwitch() {
        synchronized(mutationLock) {
            sessionRevision++
            loadRequestToken++
            detailRequestToken++
            isSelfMutating = false
            activeLoadJob?.cancel()
            activeDetailJob?.cancel()
            activeMutationJob?.cancel()
            activeLoadJob = null
            activeDetailJob = null
            activeMutationJob = null
            activeLoadSession = null
            loadedSessionOwner = null
            loadedInvalidationVersion = -1L
            lastAttemptCreateSignature = null
            _detailState.value = RemoteWalletDetailUiState.Idle
            _editorDraft.value = null
            _pendingArchive.value = null
            _mutationPhase.value = RemoteWalletMutationPhase.SessionChanged(
                "Phiên đăng nhập đã thay đổi. Dữ liệu ví trước đó đã được xóa."
            )
            repository.clearInMemoryState()
            _uiState.value = RemoteFinanceWalletsUiState.Idle
        }
    }

    private fun clearDraftInlineError() {
        if (_mutationPhase.value is RemoteWalletMutationPhase.ValidationError ||
            _mutationPhase.value is RemoteWalletMutationPhase.Rejected ||
            _mutationPhase.value is RemoteWalletMutationPhase.NetworkError
        ) {
            _mutationPhase.value = RemoteWalletMutationPhase.Idle
        }
    }

    private suspend fun handleMutationOutcome(
        action: RemoteWalletMutationAction,
        capturedSession: AuthSessionSnapshot,
        capturedRevision: Long,
        result: RemoteWalletMutationResult<RemoteFinanceWallet>,
        closeEditorOnSuccess: Boolean
    ) {
        if (capturedRevision != sessionRevision) {
            synchronized(mutationLock) { isSelfMutating = false }
            return
        }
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
            is RemoteWalletMutationResult.Success -> {
                val wallet = result.data
                synchronized(mutationLock) {
                    loadedInvalidationVersion = RemoteFinanceWalletRepository.currentInvalidationVersion()
                    isSelfMutating = false
                    _pendingArchive.value = null
                    lastAttemptCreateSignature = null
                    if (closeEditorOnSuccess) {
                        _editorDraft.value = null
                    }
                }
                val baseSuccessMessage = when (action) {
                    RemoteWalletMutationAction.CREATE ->
                        if (result.idempotencyReplayed) {
                            "Ví \"${wallet.name}\" đã được tạo trên máy chủ trước đó."
                        } else {
                            "Đã tạo ví \"${wallet.name}\"."
                        }
                    RemoteWalletMutationAction.UPDATE -> "Đã cập nhật ví \"${wallet.name}\"."
                    RemoteWalletMutationAction.ARCHIVE -> "Đã lưu trữ ví \"${wallet.name}\"."
                    RemoteWalletMutationAction.RESTORE -> "Đã khôi phục ví \"${wallet.name}\"."
                    RemoteWalletMutationAction.SET_DEFAULT -> "Đã đặt \"${wallet.name}\" làm ví mặc định."
                }
                _mutationPhase.value = RemoteWalletMutationPhase.Success(
                    action = action,
                    message = baseSuccessMessage,
                    wallet = wallet,
                    listRefreshFailed = false
                )

                val refreshSucceeded = reloadWalletsSync(activeSession, capturedRevision)
                if (!refreshSucceeded &&
                    capturedRevision == sessionRevision &&
                    sessionProvider()?.sameLogin(activeSession) == true
                ) {
                    _mutationPhase.value = RemoteWalletMutationPhase.Success(
                        action = action,
                        message = "$baseSuccessMessage Tuy nhiên không thể tải lại danh sách mới nhất; hãy bấm Làm mới để cập nhật.",
                        wallet = wallet,
                        listRefreshFailed = true
                    )
                }

                // If detail sheet is currently open for this wallet, keep its state synchronized too.
                val currentDetail = _detailState.value
                val openDetailWalletId = when (currentDetail) {
                    is RemoteWalletDetailUiState.Loaded -> currentDetail.item.metadata.walletId
                    is RemoteWalletDetailUiState.BalancesUnavailable -> currentDetail.wallet.walletId
                    is RemoteWalletDetailUiState.Loading -> currentDetail.walletId
                    else -> null
                }
                if (openDetailWalletId != null &&
                    (openDetailWalletId == wallet.walletId || action == RemoteWalletMutationAction.SET_DEFAULT)
                ) {
                    openWalletDetail(openDetailWalletId)
                }
            }
            RemoteWalletMutationResult.AuthenticationRequired -> {
                synchronized(mutationLock) {
                    isSelfMutating = false
                    _pendingArchive.value = null
                }
                _mutationPhase.value = RemoteWalletMutationPhase.Rejected(
                    action = action,
                    statusCode = 401,
                    message = "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại."
                )
            }
            RemoteWalletMutationResult.SessionChanged -> {
                clearForSessionSwitch()
            }
            is RemoteWalletMutationResult.Forbidden -> {
                synchronized(mutationLock) {
                    isSelfMutating = false
                    _pendingArchive.value = null
                }
                _mutationPhase.value = RemoteWalletMutationPhase.Rejected(
                    action = action,
                    statusCode = 403,
                    message = localizeWalletServerMessage(result.message)
                        ?: "Bạn không có quyền thực hiện thao tác này trên ví."
                )
            }
            RemoteWalletMutationResult.NotFound -> {
                synchronized(mutationLock) {
                    isSelfMutating = false
                    _pendingArchive.value = null
                }
                _mutationPhase.value = RemoteWalletMutationPhase.Rejected(
                    action = action,
                    statusCode = 404,
                    message = "Ví không còn tồn tại trên máy chủ hoặc không thuộc tài khoản hiện tại."
                )
                reloadWalletsSync(activeSession, capturedRevision)
            }
            is RemoteWalletMutationResult.ValidationError -> {
                synchronized(mutationLock) {
                    isSelfMutating = false
                    _pendingArchive.value = null
                }
                _mutationPhase.value = RemoteWalletMutationPhase.ValidationError(
                    localizeWalletServerMessage(result.message)
                        ?: "Thông tin ví không hợp lệ."
                )
            }
            is RemoteWalletMutationResult.Conflict -> {
                synchronized(mutationLock) {
                    isSelfMutating = false
                    _pendingArchive.value = null
                }
                _mutationPhase.value = RemoteWalletMutationPhase.Rejected(
                    action = action,
                    statusCode = 409,
                    message = localizeWalletServerMessage(result.message)
                        ?: "Thao tác không thể thực hiện do xung đột dữ liệu trên máy chủ."
                )
                reloadWalletsSync(activeSession, capturedRevision)
            }
            is RemoteWalletMutationResult.RateLimited -> {
                synchronized(mutationLock) {
                    isSelfMutating = false
                    _pendingArchive.value = null
                }
                _mutationPhase.value = RemoteWalletMutationPhase.Rejected(
                    action = action,
                    statusCode = 429,
                    message = result.message
                        ?: "Bạn thao tác quá nhanh (429). Vui lòng thử lại sau."
                )
            }
            is RemoteWalletMutationResult.ServerError -> {
                synchronized(mutationLock) {
                    isSelfMutating = false
                    _pendingArchive.value = null
                }
                _mutationPhase.value = RemoteWalletMutationPhase.Rejected(
                    action = action,
                    statusCode = result.statusCode,
                    message = localizeWalletServerMessage(result.message)
                        ?: "Máy chủ gặp sự cố (${result.statusCode}). Ứng dụng không tự động gửi lại."
                )
            }
            RemoteWalletMutationResult.NetworkError -> {
                synchronized(mutationLock) {
                    isSelfMutating = false
                    _pendingArchive.value = null
                }
                val guidance = if (action == RemoteWalletMutationAction.CREATE) {
                    "Mất kết nối mạng khi tạo ví. Ứng dụng không tự động gửi lại — bạn có thể bấm Làm mới để kiểm tra hoặc bấm Lưu ví lại (giữ nguyên mã định danh chống trùng)."
                } else {
                    "Mất kết nối mạng khi cập nhật ví. Ứng dụng không tự động gửi lại — hãy làm mới danh sách để kiểm tra trạng thái mới nhất trên máy chủ."
                }
                _mutationPhase.value = RemoteWalletMutationPhase.NetworkError(
                    action = action,
                    message = guidance
                )
            }
            RemoteWalletMutationResult.InvalidResponse -> {
                synchronized(mutationLock) {
                    isSelfMutating = false
                    _pendingArchive.value = null
                }
                _mutationPhase.value = RemoteWalletMutationPhase.Rejected(
                    action = action,
                    message = "Phản hồi từ máy chủ không hợp lệ. Hãy làm mới danh sách để kiểm tra."
                )
            }
        }
    }

    private fun loadWalletDetailInternal(
        walletId: Long,
        session: AuthSessionSnapshot,
        requestToken: Long,
        capturedRevision: Long
    ) {
        activeDetailJob = viewModelScope.launch(dispatcher) {
            val result = repository.fetchWalletDetail(walletId, boundSession = session)
            if (requestToken != detailRequestToken || capturedRevision != sessionRevision) {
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
            _detailState.value = when (result) {
                is RemoteWalletDetailResult.Success -> RemoteWalletDetailUiState.Loaded(result.item)
                is RemoteWalletDetailResult.BalancesUnavailable ->
                    RemoteWalletDetailUiState.BalancesUnavailable(result.wallet, result.reason)
                RemoteWalletDetailResult.AuthenticationRequired ->
                    RemoteWalletDetailUiState.AuthenticationRequired
                RemoteWalletDetailResult.Forbidden -> RemoteWalletDetailUiState.Forbidden
                RemoteWalletDetailResult.NotFound -> RemoteWalletDetailUiState.NotFound
                is RemoteWalletDetailResult.ValidationError -> RemoteWalletDetailUiState.InvalidResponse(walletId)
                RemoteWalletDetailResult.Conflict -> RemoteWalletDetailUiState.ServerError(409, walletId)
                is RemoteWalletDetailResult.ServerError -> RemoteWalletDetailUiState.ServerError(result.statusCode, walletId)
                RemoteWalletDetailResult.NetworkError -> RemoteWalletDetailUiState.NetworkError(walletId)
                RemoteWalletDetailResult.InvalidResponse -> RemoteWalletDetailUiState.InvalidResponse(walletId)
                RemoteWalletDetailResult.SessionChanged -> {
                    clearForSessionSwitch()
                    RemoteWalletDetailUiState.Idle
                }
            }
        }
    }

    private fun loadWallets(session: AuthSessionSnapshot) {
        activeLoadJob?.cancel()
        activeLoadSession = session
        val requestToken = ++loadRequestToken
        val capturedRevision = sessionRevision
        val versionAtStart = RemoteFinanceWalletRepository.currentInvalidationVersion()
        activeLoadJob = viewModelScope.launch(dispatcher) {
            _uiState.value = RemoteFinanceWalletsUiState.Loading
            val result = repository.load(includeArchived = true)

            if (requestToken != loadRequestToken || capturedRevision != sessionRevision) {
                return@launch
            }

            val activeSession = sessionProvider()
            if (activeSession == null || !activeSession.sameLogin(session)) {
                loadedSessionOwner = null
                loadedInvalidationVersion = -1L
                repository.clearInMemoryState()
                _uiState.value = if (activeSession == null) {
                    RemoteFinanceWalletsUiState.AuthenticationRequired
                } else {
                    RemoteFinanceWalletsUiState.Idle
                }
                return@launch
            }

            applyLoadResult(activeSession, versionAtStart, result)
        }
    }

    private suspend fun reloadWalletsSync(
        session: AuthSessionSnapshot,
        capturedRevision: Long
    ): Boolean {
        val requestToken = ++loadRequestToken
        val versionAtStart = RemoteFinanceWalletRepository.currentInvalidationVersion()
        val result = repository.load(includeArchived = true)
        if (requestToken != loadRequestToken || capturedRevision != sessionRevision) {
            return true
        }
        val activeSession = sessionProvider()
        if (activeSession == null) {
            clearForLogout()
            return false
        }
        if (!activeSession.sameLogin(session)) {
            clearForSessionSwitch()
            return false
        }
        applyLoadResult(activeSession, versionAtStart, result)
        return result is RemoteFinanceWalletState.Success ||
            result is RemoteFinanceWalletState.BalancesUnavailable
    }

    private fun applyLoadResult(
        activeSession: AuthSessionSnapshot,
        versionAtStart: Long,
        result: RemoteFinanceWalletState
    ) {
        loadedSessionOwner = activeSession
        loadedInvalidationVersion = versionAtStart
        _uiState.value = when (result) {
            is RemoteFinanceWalletState.Success -> {
                if (result.items.isEmpty()) {
                    RemoteFinanceWalletsUiState.Empty(userEmail = userEmailProvider())
                } else {
                    RemoteFinanceWalletsUiState.Success(
                        items = result.items,
                        summary = result.summary,
                        userEmail = userEmailProvider()
                    )
                }
            }
            is RemoteFinanceWalletState.BalancesUnavailable -> {
                if (result.wallets.isEmpty()) {
                    RemoteFinanceWalletsUiState.Empty(userEmail = userEmailProvider())
                } else {
                    RemoteFinanceWalletsUiState.BalancesUnavailable(
                        wallets = result.wallets,
                        reason = result.reason,
                        userEmail = userEmailProvider()
                    )
                }
            }
            RemoteFinanceWalletState.AuthenticationRequired -> {
                loadedSessionOwner = null
                RemoteFinanceWalletsUiState.AuthenticationRequired
            }
            RemoteFinanceWalletState.Forbidden -> RemoteFinanceWalletsUiState.Forbidden
            RemoteFinanceWalletState.NotFound -> RemoteFinanceWalletsUiState.NotFound
            is RemoteFinanceWalletState.ValidationError ->
                RemoteFinanceWalletsUiState.ValidationError(result.message)
            RemoteFinanceWalletState.Conflict -> RemoteFinanceWalletsUiState.Conflict
            is RemoteFinanceWalletState.ServerError ->
                RemoteFinanceWalletsUiState.ServerError(result.statusCode)
            RemoteFinanceWalletState.NetworkError -> RemoteFinanceWalletsUiState.NetworkError
            RemoteFinanceWalletState.InvalidResponse -> RemoteFinanceWalletsUiState.InvalidResponse
            RemoteFinanceWalletState.SessionChanged -> {
                loadedSessionOwner = null
                RemoteFinanceWalletsUiState.Idle
            }
            RemoteFinanceWalletState.Idle -> RemoteFinanceWalletsUiState.Idle
            RemoteFinanceWalletState.Loading -> RemoteFinanceWalletsUiState.Loading
        }
    }

    override fun onCleared() {
        activeLoadJob?.cancel()
        activeDetailJob?.cancel()
        activeMutationJob?.cancel()
        super.onCleared()
    }
}

private fun localizeWalletServerMessage(raw: String?): String? {
    val msg = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val lower = msg.lowercase(Locale.ROOT)
    return when {
        lower.contains("wallet with this name already exists") || lower.contains("already exists") ->
            "Đã tồn tại ví cùng tên trên máy chủ."
        lower.contains("archived wallet cannot be set as default") ->
            "Ví đã lưu trữ không thể đặt làm ví mặc định."
        lower.contains("wallet name must contain") || lower.contains("wallet name is required") ->
            "Tên ví phải từ 1 đến 50 ký tự."
        lower.contains("opening balance must be between") ->
            "Số dư ban đầu phải từ 0 đến 999.999.999.999.999 VND."
        lower.contains("opening balance must be a whole integer") ->
            "Số dư ban đầu phải là số nguyên VND."
        lower.contains("invalid wallet kind") ->
            "Loại ví không hợp lệ."
        lower.contains("clientuuid already exists with different payload") ->
            "Mã định danh yêu cầu bị trùng với dữ liệu khác. Vui lòng thử lại."
        lower.contains("wallet not found") ->
            "Ví không còn tồn tại trên máy chủ hoặc không thuộc tài khoản hiện tại."
        lower.contains("invalid wallet request") || lower.contains("unsupported wallet") ->
            "Thông tin yêu cầu ví không hợp lệ."
        else -> msg
    }
}
