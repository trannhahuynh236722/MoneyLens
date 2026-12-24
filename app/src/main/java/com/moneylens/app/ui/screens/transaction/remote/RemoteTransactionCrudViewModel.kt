package com.moneylens.app.ui.screens.transaction.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.TransactionOperationResult
import com.moneylens.app.data.TransactionRequest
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

sealed interface RemoteDetailUiState {
    data object Loading : RemoteDetailUiState
    data class Success(val transaction: RemoteTransaction) : RemoteDetailUiState
    data object NotFound : RemoteDetailUiState
    data object AuthenticationRequired : RemoteDetailUiState
    data object Forbidden : RemoteDetailUiState
    data object NetworkError : RemoteDetailUiState
    data class ServerError(val statusCode: Int) : RemoteDetailUiState
    data object SessionChanged : RemoteDetailUiState
}

sealed interface RemoteMutationUiState {
    data object Idle : RemoteMutationUiState
    data object InProgress : RemoteMutationUiState
    data class Success(val message: String, val transaction: RemoteTransaction? = null) : RemoteMutationUiState
    data class ValidationError(val message: String) : RemoteMutationUiState
    data class NetworkError(val isCreate: Boolean = false) : RemoteMutationUiState
    data class ServerError(val statusCode: Int) : RemoteMutationUiState
    data object NotFound : RemoteMutationUiState
    data object Forbidden : RemoteMutationUiState
    data object AuthenticationRequired : RemoteMutationUiState
    data object NonManualEditRejected : RemoteMutationUiState
}

/**
 * ViewModel managing remote transaction detail, creation, editing, and deletion.
 * Enforces authentication checks before any write operation.
 * Prevents editing non-MANUAL transactions.
 * Never performs automatic retries on POST network failures.
 */
class RemoteTransactionCrudViewModel(
    private val repository: RemoteTransactionRepository = RemoteTransactionRepository(),
    private val sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val _detailState = MutableStateFlow<RemoteDetailUiState>(RemoteDetailUiState.Loading)
    val detailState: StateFlow<RemoteDetailUiState> = _detailState.asStateFlow()

    private val _mutationState = MutableStateFlow<RemoteMutationUiState>(RemoteMutationUiState.Idle)
    val mutationState: StateFlow<RemoteMutationUiState> = _mutationState.asStateFlow()

    private var loadedSessionOwner: AuthSessionSnapshot? = null
    private val mutationLock = Any()
    private var activeDetailJob: Job? = null
    private var detailRequestToken = 0L
    private var justUpdatedId = 0L

    init {
        viewModelScope.launch(dispatcher) {
            RemoteTransactionRepository.globalMutationEvents.collect {
                val current = _detailState.value
                if (current is RemoteDetailUiState.Success) {
                    val currentId = current.transaction.transactionId
                    if (currentId == justUpdatedId) {
                        justUpdatedId = 0L
                    } else {
                        loadDetail(currentId)
                    }
                }
            }
        }
    }

    fun resetMutationState() {
        _mutationState.value = RemoteMutationUiState.Idle
    }

    fun checkSession() {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            loadedSessionOwner = null
            _detailState.value = RemoteDetailUiState.AuthenticationRequired
            _mutationState.value = RemoteMutationUiState.Idle
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            loadedSessionOwner = null
            _detailState.value = RemoteDetailUiState.SessionChanged
            _mutationState.value = RemoteMutationUiState.Idle
        }
    }

    fun loadDetail(transactionId: Long) {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            loadedSessionOwner = null
            _detailState.value = RemoteDetailUiState.AuthenticationRequired
            return
        }

        if (transactionId <= 0) {
            _detailState.value = RemoteDetailUiState.NotFound
            return
        }

        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            loadedSessionOwner = null
            _detailState.value = RemoteDetailUiState.SessionChanged
        }

        activeDetailJob?.cancel()
        val requestToken = ++detailRequestToken

        activeDetailJob = viewModelScope.launch(dispatcher) {
            _detailState.value = RemoteDetailUiState.Loading
            val result = repository.getTransaction(transactionId)

            if (requestToken != detailRequestToken) {
                // Outdated response from previous request, discard
                return@launch
            }

            val activeSession = sessionProvider()
            if (activeSession == null) {
                loadedSessionOwner = null
                _detailState.value = RemoteDetailUiState.AuthenticationRequired
                return@launch
            }
            if (!activeSession.sameLogin(currentSession)) {
                loadedSessionOwner = null
                _detailState.value = RemoteDetailUiState.SessionChanged
                return@launch
            }

            loadedSessionOwner = activeSession
            _detailState.value = when (result) {
                is TransactionOperationResult.Success -> RemoteDetailUiState.Success(result.data)
                is TransactionOperationResult.NotFound -> RemoteDetailUiState.NotFound
                is TransactionOperationResult.AuthenticationRequired -> RemoteDetailUiState.AuthenticationRequired
                is TransactionOperationResult.Forbidden -> RemoteDetailUiState.Forbidden
                is TransactionOperationResult.NetworkError -> RemoteDetailUiState.NetworkError
                is TransactionOperationResult.ServerError -> RemoteDetailUiState.ServerError(result.statusCode)
                is TransactionOperationResult.SessionChanged -> RemoteDetailUiState.SessionChanged
                is TransactionOperationResult.ValidationError -> RemoteDetailUiState.NotFound
                is TransactionOperationResult.InvalidResponse -> RemoteDetailUiState.ServerError(500)
            }
        }
    }

    fun createTransaction(request: TransactionRequest, onSuccess: () -> Unit = {}) {
        val capturedSession: AuthSessionSnapshot
        synchronized(mutationLock) {
            if (_mutationState.value is RemoteMutationUiState.InProgress) {
                return
            }
            val currentSession = sessionProvider()
            if (currentSession == null) {
                _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                return
            }
            capturedSession = currentSession
            // Set synchronous lock state before launch to prevent double submit
            _mutationState.value = RemoteMutationUiState.InProgress
        }

        viewModelScope.launch(dispatcher) {
            try {
                // If session changed before sending request, do not send write operation
                val activeSessionBefore = sessionProvider()
                if (activeSessionBefore == null || !activeSessionBefore.sameLogin(capturedSession)) {
                    _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                    return@launch
                }

                val result = repository.createTransaction(request, boundSession = capturedSession)

                // If session changed while request was in-flight, discard old session result and callback
                val activeSessionAfter = sessionProvider()
                if (activeSessionAfter == null || !activeSessionAfter.sameLogin(capturedSession)) {
                    _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                    return@launch
                }

                when (result) {
                    is TransactionOperationResult.Success -> {
                        _mutationState.value = RemoteMutationUiState.Success("Tạo giao dịch thành công", result.data)
                        RemoteTransactionRepository.notifyMutation()
                        onSuccess()
                    }
                    is TransactionOperationResult.SessionChanged -> {
                        _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                    }
                    is TransactionOperationResult.ValidationError -> {
                        _mutationState.value = RemoteMutationUiState.ValidationError(result.message ?: "Dữ liệu không hợp lệ")
                    }
                    is TransactionOperationResult.NetworkError -> {
                        // Critical safety requirement: Warn user transaction may have been created on server; do not auto retry.
                        _mutationState.value = RemoteMutationUiState.NetworkError(isCreate = true)
                    }
                    is TransactionOperationResult.AuthenticationRequired -> {
                        _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                    }
                    is TransactionOperationResult.Forbidden -> {
                        _mutationState.value = RemoteMutationUiState.Forbidden
                    }
                    is TransactionOperationResult.ServerError -> {
                        _mutationState.value = RemoteMutationUiState.ServerError(result.statusCode)
                    }
                    else -> {
                        _mutationState.value = RemoteMutationUiState.ServerError(500)
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                _mutationState.value = RemoteMutationUiState.ServerError(500)
            }
        }
    }

    fun updateTransaction(id: Long, sourceType: String?, request: TransactionRequest, onSuccess: () -> Unit = {}) {
        val capturedSession: AuthSessionSnapshot
        synchronized(mutationLock) {
            if (_mutationState.value is RemoteMutationUiState.InProgress) {
                return
            }
            val currentSession = sessionProvider()
            if (currentSession == null) {
                _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                return
            }

            // Rule: Only MANUAL transactions can be updated; null must be rejected
            if (sourceType != "MANUAL") {
                _mutationState.value = RemoteMutationUiState.NonManualEditRejected
                return
            }

            // Only allow PUT when detailState is Success.
            // Block Loading, NotFound, SessionChanged, AuthenticationRequired and any other state.
            val currentDetail = _detailState.value
            if (currentDetail !is RemoteDetailUiState.Success) {
                _mutationState.value = when (currentDetail) {
                    is RemoteDetailUiState.AuthenticationRequired,
                    is RemoteDetailUiState.SessionChanged -> RemoteMutationUiState.AuthenticationRequired
                    is RemoteDetailUiState.Forbidden -> RemoteMutationUiState.Forbidden
                    else -> RemoteMutationUiState.NotFound
                }
                return
            }

            // transactionId of detailState must match id to edit
            if (currentDetail.transaction.transactionId != id || id <= 0) {
                _mutationState.value = RemoteMutationUiState.NotFound
                return
            }

            // sourceType of loaded record must also be exactly MANUAL
            if (currentDetail.transaction.sourceType != "MANUAL") {
                _mutationState.value = RemoteMutationUiState.NonManualEditRejected
                return
            }

            capturedSession = currentSession
            // Set synchronous lock state before launch to prevent double submit
            _mutationState.value = RemoteMutationUiState.InProgress
        }

        viewModelScope.launch(dispatcher) {
            try {
                // If session changed before sending request, do not send write operation
                val activeSessionBefore = sessionProvider()
                if (activeSessionBefore == null || !activeSessionBefore.sameLogin(capturedSession)) {
                    _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                    return@launch
                }

                val result = repository.updateTransaction(id, request, boundSession = capturedSession)

                // If session changed while request was in-flight, discard old session result and callback
                val activeSessionAfter = sessionProvider()
                if (activeSessionAfter == null || !activeSessionAfter.sameLogin(capturedSession)) {
                    _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                    return@launch
                }

                when (result) {
                    is TransactionOperationResult.Success -> {
                        // Refresh detail after update
                        justUpdatedId = id
                        _detailState.value = RemoteDetailUiState.Success(result.data)
                        _mutationState.value = RemoteMutationUiState.Success("Cập nhật giao dịch thành công", result.data)
                        RemoteTransactionRepository.notifyMutation()
                        onSuccess()
                    }
                    is TransactionOperationResult.SessionChanged -> {
                        _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                    }
                    is TransactionOperationResult.ValidationError -> {
                        _mutationState.value = RemoteMutationUiState.ValidationError(result.message ?: "Dữ liệu không hợp lệ")
                    }
                    is TransactionOperationResult.NotFound -> {
                        _mutationState.value = RemoteMutationUiState.NotFound
                    }
                    is TransactionOperationResult.NetworkError -> {
                        _mutationState.value = RemoteMutationUiState.NetworkError(isCreate = false)
                    }
                    is TransactionOperationResult.AuthenticationRequired -> {
                        _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                    }
                    is TransactionOperationResult.Forbidden -> {
                        _mutationState.value = RemoteMutationUiState.Forbidden
                    }
                    is TransactionOperationResult.ServerError -> {
                        _mutationState.value = RemoteMutationUiState.ServerError(result.statusCode)
                    }
                    else -> {
                        _mutationState.value = RemoteMutationUiState.ServerError(500)
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                _mutationState.value = RemoteMutationUiState.ServerError(500)
            }
        }
    }

    fun deleteTransaction(
        id: Long,
        onSuccess: () -> Unit = {},
        onConfirmedDelete: (suspend () -> Unit)? = null
    ) {
        val capturedSession: AuthSessionSnapshot
        synchronized(mutationLock) {
            if (_mutationState.value is RemoteMutationUiState.InProgress) {
                return
            }
            val currentSession = sessionProvider()
            if (currentSession == null) {
                _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                return
            }

            if (id <= 0) {
                _mutationState.value = RemoteMutationUiState.NotFound
                return
            }

            capturedSession = currentSession
            // Set synchronous lock state before launch to prevent double submit
            _mutationState.value = RemoteMutationUiState.InProgress
        }

        viewModelScope.launch(dispatcher) {
            try {
                // If session changed before sending request, do not send write operation
                val activeSessionBefore = sessionProvider()
                if (activeSessionBefore == null || !activeSessionBefore.sameLogin(capturedSession)) {
                    _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                    return@launch
                }

                val result = repository.deleteTransaction(id, boundSession = capturedSession)

                // If session changed while request was in-flight, discard old session result and callback
                val activeSessionAfter = sessionProvider()
                if (activeSessionAfter == null || !activeSessionAfter.sameLogin(capturedSession)) {
                    _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                    return@launch
                }

                when (result) {
                    is TransactionOperationResult.Success -> {
                        onConfirmedDelete?.let { cleanup ->
                            runCatching { cleanup() }
                        }
                        _mutationState.value = RemoteMutationUiState.Success("Đã xóa giao dịch thành công")
                        RemoteTransactionRepository.notifyMutation()
                        onSuccess()
                    }
                    is TransactionOperationResult.SessionChanged -> {
                        _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                    }
                    is TransactionOperationResult.NotFound -> {
                        _mutationState.value = RemoteMutationUiState.NotFound
                    }
                    is TransactionOperationResult.NetworkError -> {
                        _mutationState.value = RemoteMutationUiState.NetworkError(isCreate = false)
                    }
                    is TransactionOperationResult.AuthenticationRequired -> {
                        _mutationState.value = RemoteMutationUiState.AuthenticationRequired
                    }
                    is TransactionOperationResult.Forbidden -> {
                        _mutationState.value = RemoteMutationUiState.Forbidden
                    }
                    is TransactionOperationResult.ServerError -> {
                        _mutationState.value = RemoteMutationUiState.ServerError(result.statusCode)
                    }
                    else -> {
                        _mutationState.value = RemoteMutationUiState.ServerError(500)
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                _mutationState.value = RemoteMutationUiState.ServerError(500)
            }
        }
    }
}
