package com.moneylens.app.ui.screens.transaction.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.RemoteTransactionState
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface RemoteTransactionUiState {
    data object Idle : RemoteTransactionUiState
    data object Loading : RemoteTransactionUiState
    data class Success(
        val transactions: List<RemoteTransaction>,
        val userEmail: String? = null
    ) : RemoteTransactionUiState
    data object Empty : RemoteTransactionUiState
    data object AuthenticationRequired : RemoteTransactionUiState
    data object Forbidden : RemoteTransactionUiState
    data class ServerError(val statusCode: Int) : RemoteTransactionUiState
    data object NetworkError : RemoteTransactionUiState
    data object InvalidResponse : RemoteTransactionUiState
}

/**
 * ViewModel for viewing read-only remote transactions from backend.
 * Never mutates local stores (TransactionStore, FinanceStore).
 * Strictly guards against displaying previous account data after logout or account switch.
 */
class RemoteTransactionListViewModel(
    private val repository: RemoteTransactionRepository = RemoteTransactionRepository(),
    private val sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() },
    private val dispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO
) : ViewModel() {

    private val _uiState = MutableStateFlow<RemoteTransactionUiState>(RemoteTransactionUiState.Idle)
    val uiState: StateFlow<RemoteTransactionUiState> = _uiState.asStateFlow()

    private var loadedSessionOwner: AuthSessionSnapshot? = null
    private var activeLoadSession: AuthSessionSnapshot? = null
    private var activeLoadJob: kotlinx.coroutines.Job? = null
    private var loadRequestToken = 0L

    init {
        viewModelScope.launch(dispatcher) {
            repository.mutationEvents.collect {
                refresh()
            }
        }
        viewModelScope.launch(dispatcher) {
            RemoteTransactionRepository.globalMutationEvents.collect {
                refresh()
            }
        }
    }

    fun checkSessionAndLoad(forceRefresh: Boolean = false) {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            activeLoadJob?.cancel()
            activeLoadSession = null
            loadedSessionOwner = null
            _uiState.value = RemoteTransactionUiState.AuthenticationRequired
            return
        }

        // If session switched since last load, immediately discard previous data
        if (loadedSessionOwner?.sameLogin(currentSession) != true) {
            loadedSessionOwner = null
            if (activeLoadJob?.isActive != true || activeLoadSession?.sameLogin(currentSession) != true) {
                _uiState.value = RemoteTransactionUiState.Idle
            }
        }

        if (!forceRefresh) {
            if ((_uiState.value is RemoteTransactionUiState.Success ||
                    _uiState.value is RemoteTransactionUiState.Empty) &&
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

        loadTransactions(currentSession)
    }

    fun refresh() {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            activeLoadJob?.cancel()
            activeLoadSession = null
            loadedSessionOwner = null
            _uiState.value = RemoteTransactionUiState.AuthenticationRequired
            return
        }
        loadTransactions(currentSession)
    }

    private fun loadTransactions(session: AuthSessionSnapshot) {
        activeLoadJob?.cancel()
        activeLoadSession = session
        val requestToken = ++loadRequestToken
        activeLoadJob = viewModelScope.launch(dispatcher) {
            _uiState.value = RemoteTransactionUiState.Loading
            val result = repository.load()

            if (requestToken != loadRequestToken) {
                return@launch
            }

            // Guard against logout or account switch while network call was in-flight
            val activeSession = sessionProvider()
            if (activeSession == null || !activeSession.sameLogin(session)) {
                loadedSessionOwner = null
                _uiState.value = if (activeSession == null) {
                    RemoteTransactionUiState.AuthenticationRequired
                } else {
                    RemoteTransactionUiState.Idle
                }
                return@launch
            }

            loadedSessionOwner = activeSession
            _uiState.value = when (result) {
                is RemoteTransactionState.Success -> {
                    if (result.items.isEmpty()) {
                        RemoteTransactionUiState.Empty
                    } else {
                        RemoteTransactionUiState.Success(
                            transactions = result.items,
                            userEmail = AuthSessionStore.currentUser?.email
                        )
                    }
                }
                is RemoteTransactionState.AuthenticationRequired -> RemoteTransactionUiState.AuthenticationRequired
                is RemoteTransactionState.Forbidden -> RemoteTransactionUiState.Forbidden
                is RemoteTransactionState.ServerError -> RemoteTransactionUiState.ServerError(result.statusCode)
                is RemoteTransactionState.NetworkError -> RemoteTransactionUiState.NetworkError
                is RemoteTransactionState.InvalidResponse -> RemoteTransactionUiState.InvalidResponse
                is RemoteTransactionState.SessionChanged -> RemoteTransactionUiState.Idle
                is RemoteTransactionState.Idle -> RemoteTransactionUiState.Idle
                is RemoteTransactionState.Loading -> RemoteTransactionUiState.Loading
            }
        }
    }
}
