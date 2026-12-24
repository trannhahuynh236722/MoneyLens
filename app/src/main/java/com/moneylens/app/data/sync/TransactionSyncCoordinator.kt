package com.moneylens.app.data.sync

import android.content.Context
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.TransactionOperationResult
import com.moneylens.app.data.TransactionRequest
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.NetworkMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SyncUiState(
    val pendingCount: Int = 0,
    val isSyncing: Boolean = false,
    val lastSyncMessage: String? = null,
    val lastError: String? = null
)

/**
 * Coordinates automatic and manual synchronization of offline-created transactions
 * back to the Spring Boot / MariaDB backend once authentication and network are available.
 */
object TransactionSyncCoordinator {
    private val syncMutex = Mutex()
    private val _state = MutableStateFlow(SyncUiState())
    val state: StateFlow<SyncUiState> = _state.asStateFlow()

    fun refreshPendingCount(context: Context) {
        val userId = AuthSessionStore.snapshotOrNull()?.userId
        val count = if (userId != null) {
            PendingTransactionSyncStore(context).countForUser(userId)
        } else {
            0
        }
        _state.value = _state.value.copy(pendingCount = count)
    }

    fun enqueueOfflineTransaction(
        context: Context,
        userId: String,
        request: TransactionRequest
    ): PendingTransactionItem {
        val store = PendingTransactionSyncStore(context)
        val item = store.enqueue(ownerUserId = userId, request = request)
        val count = store.countForUser(userId)
        _state.value = _state.value.copy(
            pendingCount = count,
            lastSyncMessage = null,
            lastError = null
        )
        return item
    }

    fun clearFeedback() {
        _state.value = _state.value.copy(lastSyncMessage = null, lastError = null)
    }

    suspend fun syncPendingIfReady(
        context: Context,
        repository: RemoteTransactionRepository = RemoteTransactionRepository(),
        sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() },
        onlineCheck: () -> Boolean = { NetworkMonitor.isOnline(context) }
    ) {
        val store = PendingTransactionSyncStore(context)
        syncPendingInternal(store, repository, sessionProvider, onlineCheck)
    }

    internal suspend fun syncPendingInternal(
        store: PendingTransactionSyncStore,
        repository: RemoteTransactionRepository,
        sessionProvider: () -> AuthSessionSnapshot?,
        onlineCheck: () -> Boolean
    ) {
        val session = sessionProvider()
        if (session == null) {
            _state.value = SyncUiState(pendingCount = 0)
            return
        }
        if (!onlineCheck()) {
            _state.value = _state.value.copy(
                pendingCount = store.countForUser(session.userId),
                isSyncing = false
            )
            return
        }

        syncMutex.withLock {
            val activeSession = sessionProvider()
            if (activeSession == null || !activeSession.sameLogin(session) || !onlineCheck()) {
                return
            }

            val pending = withContext(Dispatchers.IO) {
                store.getForUser(activeSession.userId)
            }
            if (pending.isEmpty()) {
                _state.value = _state.value.copy(pendingCount = 0, isSyncing = false)
                return
            }

            _state.value = _state.value.copy(
                pendingCount = pending.size,
                isSyncing = true,
                lastError = null
            )

            var syncedCount = 0
            var stopError: String? = null

            for (item in pending) {
                val current = sessionProvider()
                if (current == null || !current.sameLogin(activeSession) || !onlineCheck()) {
                    break
                }

                when (val result = repository.createTransaction(item.toTransactionRequest())) {
                    is TransactionOperationResult.Success -> {
                        withContext(Dispatchers.IO) {
                            store.removeByUuid(activeSession.userId, item.clientUuid)
                        }
                        syncedCount++
                    }
                    is TransactionOperationResult.NetworkError -> {
                        stopError = "Mạng không ổn định, sẽ tiếp tục đồng bộ khi kết nối lại."
                        break
                    }
                    is TransactionOperationResult.AuthenticationRequired,
                    is TransactionOperationResult.SessionChanged -> {
                        stopError = "Phiên đăng nhập thay đổi, vui lòng đăng nhập lại để đồng bộ."
                        break
                    }
                    is TransactionOperationResult.ValidationError -> {
                        stopError = result.message ?: "Có giao dịch chờ đồng bộ không hợp lệ."
                        break
                    }
                    is TransactionOperationResult.ServerError -> {
                        stopError = "Máy chủ lỗi (${result.statusCode}), sẽ thử lại sau."
                        break
                    }
                    is TransactionOperationResult.Forbidden,
                    is TransactionOperationResult.NotFound,
                    is TransactionOperationResult.InvalidResponse -> {
                        stopError = "Không thể đồng bộ giao dịch chờ lên máy chủ."
                        break
                    }
                }
            }

            val remaining = withContext(Dispatchers.IO) {
                val latestUser = sessionProvider()?.userId ?: activeSession.userId
                store.countForUser(latestUser)
            }

            if (syncedCount > 0) {
                RemoteTransactionRepository.notifyMutation()
            }

            _state.value = _state.value.copy(
                pendingCount = remaining,
                isSyncing = false,
                lastSyncMessage = if (syncedCount > 0) "Đã đồng bộ $syncedCount giao dịch lên máy chủ." else _state.value.lastSyncMessage,
                lastError = stopError
            )
        }
    }
}
