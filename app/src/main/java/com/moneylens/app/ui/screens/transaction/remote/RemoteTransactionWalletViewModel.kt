package com.moneylens.app.ui.screens.transaction.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moneylens.app.data.AssignmentMutationAction
import com.moneylens.app.data.RemoteBalanceUnavailableReason
import com.moneylens.app.data.RemoteFinanceWallet
import com.moneylens.app.data.RemoteFinanceWalletRepository
import com.moneylens.app.data.RemoteFinanceWalletState
import com.moneylens.app.data.RemoteTransactionWalletAssignment
import com.moneylens.app.data.RemoteTransactionWalletRepository
import com.moneylens.app.data.RemoteWalletBalance
import com.moneylens.app.data.TransactionWalletResult
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface RemoteTransactionWalletUiState {
    data object Idle : RemoteTransactionWalletUiState
    data object Loading : RemoteTransactionWalletUiState
    data class Loaded(
        val assignment: RemoteTransactionWalletAssignment,
        val userEmail: String? = null
    ) : RemoteTransactionWalletUiState
    data object AuthenticationRequired : RemoteTransactionWalletUiState
    data object SessionChanged : RemoteTransactionWalletUiState
    data object Forbidden : RemoteTransactionWalletUiState
    data object NotFound : RemoteTransactionWalletUiState
    data object NetworkError : RemoteTransactionWalletUiState
    data class ServerError(val statusCode: Int) : RemoteTransactionWalletUiState
    data object InvalidResponse : RemoteTransactionWalletUiState
}

data class RemoteAssignableWalletOption(
    val wallet: RemoteFinanceWallet,
    val balance: RemoteWalletBalance?
)

sealed interface RemoteWalletOptionsUiState {
    data object Idle : RemoteWalletOptionsUiState
    data object Loading : RemoteWalletOptionsUiState
    data class Ready(
        val options: List<RemoteAssignableWalletOption>,
        val balancesAvailable: Boolean,
        val unavailableReason: RemoteBalanceUnavailableReason? = null
    ) : RemoteWalletOptionsUiState
    data object Empty : RemoteWalletOptionsUiState
    data object AuthenticationRequired : RemoteWalletOptionsUiState
    data object SessionChanged : RemoteWalletOptionsUiState
    data object Forbidden : RemoteWalletOptionsUiState
    data object NetworkError : RemoteWalletOptionsUiState
    data class ServerError(val statusCode: Int) : RemoteWalletOptionsUiState
    data object InvalidResponse : RemoteWalletOptionsUiState
}

sealed interface RemoteWalletAssignmentMutationUiState {
    data object Idle : RemoteWalletAssignmentMutationUiState
    data class ConfirmingAssign(
        val targetWallet: RemoteFinanceWallet,
        val currentAssignment: RemoteTransactionWalletAssignment
    ) : RemoteWalletAssignmentMutationUiState
    data class ConfirmingUnassign(
        val currentAssignment: RemoteTransactionWalletAssignment
    ) : RemoteWalletAssignmentMutationUiState
    data class InProgress(
        val action: AssignmentMutationAction,
        val targetWalletId: Long? = null
    ) : RemoteWalletAssignmentMutationUiState
    data class Success(
        val message: String,
        val assignment: RemoteTransactionWalletAssignment
    ) : RemoteWalletAssignmentMutationUiState
    data class ValidationError(val message: String) : RemoteWalletAssignmentMutationUiState
    data class Conflict(val message: String) : RemoteWalletAssignmentMutationUiState
    data object NotFound : RemoteWalletAssignmentMutationUiState
    data object Forbidden : RemoteWalletAssignmentMutationUiState
    data object AuthenticationRequired : RemoteWalletAssignmentMutationUiState
    data object SessionChanged : RemoteWalletAssignmentMutationUiState
    data class UncertainTimeout(
        val action: AssignmentMutationAction,
        val message: String
    ) : RemoteWalletAssignmentMutationUiState
    data class PostMutationReloadPending(
        val action: AssignmentMutationAction,
        val message: String
    ) : RemoteWalletAssignmentMutationUiState
    data class ServerError(
        val statusCode: Int,
        val allowReconcile: Boolean = false
    ) : RemoteWalletAssignmentMutationUiState
    data object InvalidResponse : RemoteWalletAssignmentMutationUiState
}

/**
 * ViewModel for explicit remote Transaction–Wallet Assignment (MVP-05E1C).
 * - Never auto-assigns a default wallet or triggers PUT/DELETE on screen open.
 * - Requires explicit user confirmation before executing PUT or DELETE.
 * - Guards against double-submit via synchronous [mutationLock].
 * - Never auto-retries PUT or DELETE on network failure/timeout; exposes GET reconciliation instead.
 * - Never writes to local FinanceStore or TransactionStore.
 * - Immediately wipes in-memory state on logout or account switch.
 */
class RemoteTransactionWalletViewModel(
    private val repository: RemoteTransactionWalletRepository = RemoteTransactionWalletRepository(),
    private val walletRepository: RemoteFinanceWalletRepository = RemoteFinanceWalletRepository(),
    private val sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() },
    private val userEmailProvider: () -> String? = { AuthSessionStore.currentUser?.email },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val _assignmentState =
        MutableStateFlow<RemoteTransactionWalletUiState>(RemoteTransactionWalletUiState.Idle)
    val assignmentState: StateFlow<RemoteTransactionWalletUiState> = _assignmentState.asStateFlow()

    private val _walletOptionsState =
        MutableStateFlow<RemoteWalletOptionsUiState>(RemoteWalletOptionsUiState.Idle)
    val walletOptionsState: StateFlow<RemoteWalletOptionsUiState> = _walletOptionsState.asStateFlow()

    private val _mutationState =
        MutableStateFlow<RemoteWalletAssignmentMutationUiState>(RemoteWalletAssignmentMutationUiState.Idle)
    val mutationState: StateFlow<RemoteWalletAssignmentMutationUiState> = _mutationState.asStateFlow()

    private val mutationLock = Any()
    private var loadedSessionOwner: AuthSessionSnapshot? = null
    private var loadedTransactionId: Long? = null
    private var activeLoadJob: Job? = null
    private var activeOptionsJob: Job? = null
    private var activeOptionsSession: AuthSessionSnapshot? = null
    private var loadRequestToken = 0L
    private var optionsRequestToken = 0L

    fun checkSession() {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            clearForSessionSwitch()
        }
    }

    fun clearForLogout() {
        loadRequestToken++
        optionsRequestToken++
        activeLoadJob?.cancel()
        activeOptionsJob?.cancel()
        activeLoadJob = null
        activeOptionsJob = null
        activeOptionsSession = null
        loadedSessionOwner = null
        loadedTransactionId = null
        repository.clearInMemoryState()
        walletRepository.clearInMemoryState()
        _assignmentState.value = RemoteTransactionWalletUiState.AuthenticationRequired
        _walletOptionsState.value = RemoteWalletOptionsUiState.AuthenticationRequired
        _mutationState.value = RemoteWalletAssignmentMutationUiState.Idle
    }

    private fun clearForSessionSwitch() {
        loadRequestToken++
        optionsRequestToken++
        activeLoadJob?.cancel()
        activeOptionsJob?.cancel()
        activeLoadJob = null
        activeOptionsJob = null
        activeOptionsSession = null
        loadedSessionOwner = null
        loadedTransactionId = null
        repository.clearInMemoryState()
        walletRepository.clearInMemoryState()
        _assignmentState.value = RemoteTransactionWalletUiState.SessionChanged
        _walletOptionsState.value = RemoteWalletOptionsUiState.Idle
        _mutationState.value = RemoteWalletAssignmentMutationUiState.Idle
    }

    fun dismissMutationFeedback() {
        val current = _mutationState.value
        if (current !is RemoteWalletAssignmentMutationUiState.InProgress &&
            current !is RemoteWalletAssignmentMutationUiState.ConfirmingAssign &&
            current !is RemoteWalletAssignmentMutationUiState.ConfirmingUnassign
        ) {
            _mutationState.value = RemoteWalletAssignmentMutationUiState.Idle
        }
    }

    fun dismissConfirmation() {
        val current = _mutationState.value
        if (current is RemoteWalletAssignmentMutationUiState.ConfirmingAssign ||
            current is RemoteWalletAssignmentMutationUiState.ConfirmingUnassign
        ) {
            _mutationState.value = RemoteWalletAssignmentMutationUiState.Idle
        }
    }

    fun loadAssignment(transactionId: Long, forceRefresh: Boolean = false) {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (transactionId <= 0L) {
            loadedTransactionId = null
            _assignmentState.value = RemoteTransactionWalletUiState.NotFound
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            clearForSessionSwitch()
        }
        if (!forceRefresh &&
            loadedTransactionId == transactionId &&
            loadedSessionOwner?.sameLogin(currentSession) == true &&
            _assignmentState.value is RemoteTransactionWalletUiState.Loaded
        ) {
            return
        }

        activeLoadJob?.cancel()
        val requestToken = ++loadRequestToken
        activeLoadJob = viewModelScope.launch(dispatcher) {
            _assignmentState.value = RemoteTransactionWalletUiState.Loading
            val result = repository.getAssignment(transactionId, boundSession = currentSession)

            if (requestToken != loadRequestToken) {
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

            applyLoadedResult(activeSession, transactionId, result)
        }
    }

    fun openWalletPicker(forceRefresh: Boolean = true) {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            clearForSessionSwitch()
        }
        loadActiveWalletOptions(forceRefresh = forceRefresh)
    }

    fun loadActiveWalletOptions(forceRefresh: Boolean = false) {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (!forceRefresh &&
            activeOptionsJob?.isActive == true &&
            activeOptionsSession?.sameLogin(currentSession) == true
        ) {
            return
        }
        if (!forceRefresh &&
            _walletOptionsState.value is RemoteWalletOptionsUiState.Ready &&
            loadedSessionOwner?.sameLogin(currentSession) == true
        ) {
            return
        }

        activeOptionsJob?.cancel()
        activeOptionsSession = currentSession
        val requestToken = ++optionsRequestToken
        activeOptionsJob = viewModelScope.launch(dispatcher) {
            _walletOptionsState.value = RemoteWalletOptionsUiState.Loading
            val result = walletRepository.load(includeArchived = true)

            if (requestToken != optionsRequestToken) {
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

            _walletOptionsState.value = when (result) {
                is RemoteFinanceWalletState.Success -> {
                    val activeOnly = result.items
                        .filter { it.metadata.active && !it.metadata.archived }
                        .map { RemoteAssignableWalletOption(wallet = it.metadata, balance = it.balance) }
                    if (activeOnly.isEmpty()) {
                        RemoteWalletOptionsUiState.Empty
                    } else {
                        RemoteWalletOptionsUiState.Ready(
                            options = activeOnly,
                            balancesAvailable = true
                        )
                    }
                }
                is RemoteFinanceWalletState.BalancesUnavailable -> {
                    val activeOnly = result.wallets
                        .filter { it.active && !it.archived }
                        .map { RemoteAssignableWalletOption(wallet = it, balance = null) }
                    if (activeOnly.isEmpty()) {
                        RemoteWalletOptionsUiState.Empty
                    } else {
                        RemoteWalletOptionsUiState.Ready(
                            options = activeOnly,
                            balancesAvailable = false,
                            unavailableReason = result.reason
                        )
                    }
                }
                RemoteFinanceWalletState.AuthenticationRequired ->
                    RemoteWalletOptionsUiState.AuthenticationRequired
                RemoteFinanceWalletState.SessionChanged ->
                    RemoteWalletOptionsUiState.SessionChanged
                RemoteFinanceWalletState.Forbidden ->
                    RemoteWalletOptionsUiState.Forbidden
                RemoteFinanceWalletState.NetworkError ->
                    RemoteWalletOptionsUiState.NetworkError
                is RemoteFinanceWalletState.ServerError ->
                    RemoteWalletOptionsUiState.ServerError(result.statusCode)
                RemoteFinanceWalletState.InvalidResponse,
                is RemoteFinanceWalletState.ValidationError,
                RemoteFinanceWalletState.NotFound,
                RemoteFinanceWalletState.Conflict ->
                    RemoteWalletOptionsUiState.InvalidResponse
                RemoteFinanceWalletState.Idle,
                RemoteFinanceWalletState.Loading ->
                    RemoteWalletOptionsUiState.Loading
            }
        }
    }

    fun requestAssignConfirmation(targetWallet: RemoteFinanceWallet) {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (targetWallet.archived || !targetWallet.active) {
            _mutationState.value = RemoteWalletAssignmentMutationUiState.Conflict(
                "Không thể gắn giao dịch vào ví đã lưu trữ."
            )
            return
        }
        synchronized(mutationLock) {
            if (_mutationState.value is RemoteWalletAssignmentMutationUiState.InProgress) {
                return
            }
            val loaded = _assignmentState.value as? RemoteTransactionWalletUiState.Loaded ?: return
            if (loadedSessionOwner?.sameLogin(currentSession) != true) {
                clearForSessionSwitch()
                return
            }
            _mutationState.value = RemoteWalletAssignmentMutationUiState.ConfirmingAssign(
                targetWallet = targetWallet,
                currentAssignment = loaded.assignment
            )
        }
    }

    fun requestUnassignConfirmation() {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        synchronized(mutationLock) {
            if (_mutationState.value is RemoteWalletAssignmentMutationUiState.InProgress) {
                return
            }
            val loaded = _assignmentState.value as? RemoteTransactionWalletUiState.Loaded ?: return
            if (!loaded.assignment.assigned) {
                return
            }
            if (loadedSessionOwner?.sameLogin(currentSession) != true) {
                clearForSessionSwitch()
                return
            }
            _mutationState.value = RemoteWalletAssignmentMutationUiState.ConfirmingUnassign(
                currentAssignment = loaded.assignment
            )
        }
    }

    fun confirmAssign(transactionId: Long) {
        val capturedSession: AuthSessionSnapshot
        val targetWallet: RemoteFinanceWallet
        val wasReassign: Boolean
        synchronized(mutationLock) {
            if (_mutationState.value is RemoteWalletAssignmentMutationUiState.InProgress) {
                return
            }
            val currentSession = sessionProvider()
            if (currentSession == null) {
                clearForLogout()
                _mutationState.value = RemoteWalletAssignmentMutationUiState.AuthenticationRequired
                return
            }
            val confirming = _mutationState.value as? RemoteWalletAssignmentMutationUiState.ConfirmingAssign
                ?: return
            val loaded = _assignmentState.value as? RemoteTransactionWalletUiState.Loaded
                ?: return
            if (transactionId <= 0L ||
                loadedTransactionId != transactionId ||
                loaded.assignment.transactionId != transactionId ||
                confirming.currentAssignment.transactionId != transactionId
            ) {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.NotFound
                return
            }
            if (loadedSessionOwner?.sameLogin(currentSession) != true) {
                clearForSessionSwitch()
                _mutationState.value = RemoteWalletAssignmentMutationUiState.SessionChanged
                return
            }
            if (confirming.targetWallet.archived || !confirming.targetWallet.active) {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.Conflict(
                    "Không thể gắn giao dịch vào ví đã lưu trữ."
                )
                return
            }

            capturedSession = currentSession
            targetWallet = confirming.targetWallet
            wasReassign = loaded.assignment.assigned
            _mutationState.value = RemoteWalletAssignmentMutationUiState.InProgress(
                action = AssignmentMutationAction.ASSIGN,
                targetWalletId = targetWallet.walletId
            )
        }

        viewModelScope.launch(dispatcher) {
            try {
                val activeBefore = sessionProvider()
                if (activeBefore == null) {
                    clearForLogout()
                    _mutationState.value = RemoteWalletAssignmentMutationUiState.AuthenticationRequired
                    return@launch
                }
                if (!activeBefore.sameLogin(capturedSession)) {
                    clearForSessionSwitch()
                    _mutationState.value = RemoteWalletAssignmentMutationUiState.SessionChanged
                    return@launch
                }

                val result = repository.assignWallet(
                    transactionId = transactionId,
                    walletId = targetWallet.walletId,
                    boundSession = capturedSession
                )

                val activeAfter = sessionProvider()
                if (activeAfter == null) {
                    clearForLogout()
                    _mutationState.value = RemoteWalletAssignmentMutationUiState.AuthenticationRequired
                    return@launch
                }
                if (!activeAfter.sameLogin(capturedSession)) {
                    clearForSessionSwitch()
                    _mutationState.value = RemoteWalletAssignmentMutationUiState.SessionChanged
                    return@launch
                }

                handleMutationResult(
                    activeSession = activeAfter,
                    transactionId = transactionId,
                    result = result,
                    successMessage = if (wasReassign) {
                        "Đã đổi ví cho giao dịch thành công."
                    } else {
                        "Đã gắn ví cho giao dịch thành công."
                    }
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.ServerError(
                    statusCode = 500,
                    allowReconcile = true
                )
            }
        }
    }

    fun confirmUnassign(transactionId: Long) {
        val capturedSession: AuthSessionSnapshot
        synchronized(mutationLock) {
            if (_mutationState.value is RemoteWalletAssignmentMutationUiState.InProgress) {
                return
            }
            val currentSession = sessionProvider()
            if (currentSession == null) {
                clearForLogout()
                _mutationState.value = RemoteWalletAssignmentMutationUiState.AuthenticationRequired
                return
            }
            val confirming = _mutationState.value as? RemoteWalletAssignmentMutationUiState.ConfirmingUnassign
                ?: return
            val loaded = _assignmentState.value as? RemoteTransactionWalletUiState.Loaded
                ?: return
            if (transactionId <= 0L ||
                loadedTransactionId != transactionId ||
                loaded.assignment.transactionId != transactionId ||
                confirming.currentAssignment.transactionId != transactionId
            ) {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.NotFound
                return
            }
            if (loadedSessionOwner?.sameLogin(currentSession) != true) {
                clearForSessionSwitch()
                _mutationState.value = RemoteWalletAssignmentMutationUiState.SessionChanged
                return
            }

            capturedSession = currentSession
            _mutationState.value = RemoteWalletAssignmentMutationUiState.InProgress(
                action = AssignmentMutationAction.UNASSIGN,
                targetWalletId = null
            )
        }

        viewModelScope.launch(dispatcher) {
            try {
                val activeBefore = sessionProvider()
                if (activeBefore == null) {
                    clearForLogout()
                    _mutationState.value = RemoteWalletAssignmentMutationUiState.AuthenticationRequired
                    return@launch
                }
                if (!activeBefore.sameLogin(capturedSession)) {
                    clearForSessionSwitch()
                    _mutationState.value = RemoteWalletAssignmentMutationUiState.SessionChanged
                    return@launch
                }

                val result = repository.unassignWallet(
                    transactionId = transactionId,
                    boundSession = capturedSession
                )

                val activeAfter = sessionProvider()
                if (activeAfter == null) {
                    clearForLogout()
                    _mutationState.value = RemoteWalletAssignmentMutationUiState.AuthenticationRequired
                    return@launch
                }
                if (!activeAfter.sameLogin(capturedSession)) {
                    clearForSessionSwitch()
                    _mutationState.value = RemoteWalletAssignmentMutationUiState.SessionChanged
                    return@launch
                }

                handleMutationResult(
                    activeSession = activeAfter,
                    transactionId = transactionId,
                    result = result,
                    successMessage = "Đã bỏ gắn ví khỏi giao dịch."
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.ServerError(
                    statusCode = 500,
                    allowReconcile = true
                )
            }
        }
    }

    /**
     * Explicit reconciliation after uncertain PUT/DELETE timeout or post-mutation reload failure.
     * Strictly performs GET only — never resends PUT or DELETE.
     */
    fun reconcileAfterUncertainMutation(transactionId: Long) {
        val capturedSession: AuthSessionSnapshot
        synchronized(mutationLock) {
            if (_mutationState.value is RemoteWalletAssignmentMutationUiState.InProgress) {
                return
            }
            val currentSession = sessionProvider()
            if (currentSession == null) {
                clearForLogout()
                _mutationState.value = RemoteWalletAssignmentMutationUiState.AuthenticationRequired
                return
            }
            if (transactionId <= 0L) {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.NotFound
                return
            }
            capturedSession = currentSession
            _mutationState.value = RemoteWalletAssignmentMutationUiState.InProgress(
                action = AssignmentMutationAction.ASSIGN,
                targetWalletId = null
            )
        }

        viewModelScope.launch(dispatcher) {
            try {
                val result = repository.getAssignment(transactionId, boundSession = capturedSession)

                val activeAfter = sessionProvider()
                if (activeAfter == null) {
                    clearForLogout()
                    _mutationState.value = RemoteWalletAssignmentMutationUiState.AuthenticationRequired
                    return@launch
                }
                if (!activeAfter.sameLogin(capturedSession)) {
                    clearForSessionSwitch()
                    _mutationState.value = RemoteWalletAssignmentMutationUiState.SessionChanged
                    return@launch
                }

                when (result) {
                    is TransactionWalletResult.Success -> {
                        loadedSessionOwner = activeAfter
                        loadedTransactionId = transactionId
                        _assignmentState.value = RemoteTransactionWalletUiState.Loaded(
                            assignment = result.data,
                            userEmail = userEmailProvider()
                        )
                        _mutationState.value = RemoteWalletAssignmentMutationUiState.Success(
                            message = "Đã đồng bộ trạng thái gắn ví từ máy chủ.",
                            assignment = result.data
                        )
                    }
                    TransactionWalletResult.NetworkError -> {
                        _mutationState.value = RemoteWalletAssignmentMutationUiState.UncertainTimeout(
                            action = AssignmentMutationAction.ASSIGN,
                            message = "Chưa thể kiểm tra lại trạng thái từ máy chủ. Vui lòng thử lại."
                        )
                    }
                    is TransactionWalletResult.ServerError -> {
                        _mutationState.value = RemoteWalletAssignmentMutationUiState.ServerError(
                            statusCode = result.statusCode,
                            allowReconcile = true
                        )
                    }
                    TransactionWalletResult.AuthenticationRequired -> {
                        clearForLogout()
                        _mutationState.value = RemoteWalletAssignmentMutationUiState.AuthenticationRequired
                    }
                    TransactionWalletResult.SessionChanged -> {
                        clearForSessionSwitch()
                        _mutationState.value = RemoteWalletAssignmentMutationUiState.SessionChanged
                    }
                    TransactionWalletResult.NotFound -> {
                        _assignmentState.value = RemoteTransactionWalletUiState.NotFound
                        _mutationState.value = RemoteWalletAssignmentMutationUiState.NotFound
                    }
                    TransactionWalletResult.Forbidden -> {
                        _assignmentState.value = RemoteTransactionWalletUiState.Forbidden
                        _mutationState.value = RemoteWalletAssignmentMutationUiState.Forbidden
                    }
                    else -> {
                        _mutationState.value = RemoteWalletAssignmentMutationUiState.InvalidResponse
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.ServerError(
                    statusCode = 500,
                    allowReconcile = true
                )
            }
        }
    }

    private fun applyLoadedResult(
        activeSession: AuthSessionSnapshot,
        transactionId: Long,
        result: TransactionWalletResult<RemoteTransactionWalletAssignment>
    ) {
        when (result) {
            is TransactionWalletResult.Success -> {
                loadedSessionOwner = activeSession
                loadedTransactionId = transactionId
                _assignmentState.value = RemoteTransactionWalletUiState.Loaded(
                    assignment = result.data,
                    userEmail = userEmailProvider()
                )
            }
            TransactionWalletResult.AuthenticationRequired -> clearForLogout()
            TransactionWalletResult.SessionChanged -> clearForSessionSwitch()
            TransactionWalletResult.Forbidden -> {
                loadedSessionOwner = activeSession
                loadedTransactionId = transactionId
                _assignmentState.value = RemoteTransactionWalletUiState.Forbidden
            }
            TransactionWalletResult.NotFound -> {
                loadedSessionOwner = activeSession
                loadedTransactionId = transactionId
                _assignmentState.value = RemoteTransactionWalletUiState.NotFound
            }
            TransactionWalletResult.NetworkError -> {
                loadedSessionOwner = activeSession
                loadedTransactionId = transactionId
                _assignmentState.value = RemoteTransactionWalletUiState.NetworkError
            }
            is TransactionWalletResult.ServerError -> {
                loadedSessionOwner = activeSession
                loadedTransactionId = transactionId
                _assignmentState.value = RemoteTransactionWalletUiState.ServerError(result.statusCode)
            }
            else -> {
                loadedSessionOwner = activeSession
                loadedTransactionId = transactionId
                _assignmentState.value = RemoteTransactionWalletUiState.InvalidResponse
            }
        }
    }

    private fun handleMutationResult(
        activeSession: AuthSessionSnapshot,
        transactionId: Long,
        result: TransactionWalletResult<RemoteTransactionWalletAssignment>,
        successMessage: String
    ) {
        when (result) {
            is TransactionWalletResult.Success -> {
                loadedSessionOwner = activeSession
                loadedTransactionId = transactionId
                _assignmentState.value = RemoteTransactionWalletUiState.Loaded(
                    assignment = result.data,
                    userEmail = userEmailProvider()
                )
                _mutationState.value = RemoteWalletAssignmentMutationUiState.Success(
                    message = successMessage,
                    assignment = result.data
                )
            }
            is TransactionWalletResult.Conflict -> {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.Conflict(
                    "Ví được chọn đã lưu trữ hoặc không khả dụng. Vui lòng chọn ví đang hoạt động."
                )
            }
            is TransactionWalletResult.ValidationError -> {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.ValidationError(
                    result.message ?: "Yêu cầu gắn ví không hợp lệ."
                )
            }
            TransactionWalletResult.NotFound -> {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.NotFound
            }
            TransactionWalletResult.Forbidden -> {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.Forbidden
            }
            TransactionWalletResult.AuthenticationRequired -> {
                clearForLogout()
                _mutationState.value = RemoteWalletAssignmentMutationUiState.AuthenticationRequired
            }
            TransactionWalletResult.SessionChanged -> {
                clearForSessionSwitch()
                _mutationState.value = RemoteWalletAssignmentMutationUiState.SessionChanged
            }
            is TransactionWalletResult.UncertainMutationTimeout -> {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.UncertainTimeout(
                    action = result.action,
                    message = result.message
                )
            }
            is TransactionWalletResult.PostMutationReloadFailed -> {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.PostMutationReloadPending(
                    action = result.action,
                    message = "Đã cập nhật trên máy chủ nhưng chưa tải lại được trạng thái mới nhất. Vui lòng bấm \"Kiểm tra lại trạng thái\"."
                )
            }
            is TransactionWalletResult.ServerError -> {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.ServerError(
                    statusCode = result.statusCode,
                    allowReconcile = true
                )
            }
            TransactionWalletResult.NetworkError -> {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.UncertainTimeout(
                    action = AssignmentMutationAction.ASSIGN,
                    message = "Lỗi kết nối mạng. Vui lòng bấm \"Kiểm tra lại trạng thái\" để đồng bộ."
                )
            }
            TransactionWalletResult.InvalidResponse -> {
                _mutationState.value = RemoteWalletAssignmentMutationUiState.InvalidResponse
            }
        }
    }

    override fun onCleared() {
        activeLoadJob?.cancel()
        activeOptionsJob?.cancel()
        super.onCleared()
    }
}
