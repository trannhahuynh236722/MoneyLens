package com.moneylens.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.auth.DefaultSessionRefreshCoordinator
import com.moneylens.app.data.auth.SessionRefreshResult
import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.Response
import java.io.IOException
import java.math.BigDecimal
import com.moneylens.app.ui.screens.transaction.TransactionItemUi
import com.moneylens.app.ui.screens.transaction.ReceiptBreakdownUi
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

data class RemoteTransaction(
    val transactionId: Long,
    val categoryId: Long?,
    val transactionType: String,
    val title: String,
    val amount: BigDecimal,
    val merchantName: String?,
    val transactionDate: LocalDateTime,
    val note: String?,
    val sourceType: String?,
    val items: List<TransactionItemUi> = emptyList(),
    val itemTotalWarning: String? = null,
    val receiptBreakdown: ReceiptBreakdownUi? = null
)

data class TransactionRequest(
    val transactionType: String,
    val title: String,
    val amount: BigDecimal,
    val transactionDate: LocalDateTime,
    val categoryId: Long? = null,
    val note: String? = null
)

sealed interface TransactionOperationResult<out T> {
    data class Success<T>(val data: T) : TransactionOperationResult<T>
    data object AuthenticationRequired : TransactionOperationResult<Nothing>
    data object Forbidden : TransactionOperationResult<Nothing>
    data object NotFound : TransactionOperationResult<Nothing>
    data class ValidationError(val message: String? = null) : TransactionOperationResult<Nothing>
    data class ServerError(val statusCode: Int) : TransactionOperationResult<Nothing>
    data object NetworkError : TransactionOperationResult<Nothing>
    data object InvalidResponse : TransactionOperationResult<Nothing>
    data object SessionChanged : TransactionOperationResult<Nothing>
}

sealed interface RemoteTransactionState {
    data object Idle : RemoteTransactionState
    data object Loading : RemoteTransactionState
    data class Success(val items: List<RemoteTransaction>) : RemoteTransactionState
    data object AuthenticationRequired : RemoteTransactionState
    data object Forbidden : RemoteTransactionState
    data class ServerError(val statusCode: Int) : RemoteTransactionState
    data object NetworkError : RemoteTransactionState
    data object InvalidResponse : RemoteTransactionState
    data object SessionChanged : RemoteTransactionState
}

/** Remote transaction repository. Has no Context, preferences, local store, image or wallet dependency.
 * Keep this repository scoped to its consumer. Read state again after any session change;
 * success values are never exposed as current state for a different login.
 */
class RemoteTransactionRepository private constructor(
    api: TransactionApi?,
    private val sessionProvider: () -> AuthSessionSnapshot?,
    private val sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
    private val nowMillisProvider: () -> Long,
    @Suppress("UNUSED_PARAMETER") internalMarker: Boolean
) {
    @JvmOverloads
    constructor(
        api: TransactionApi? = null,
        sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() }
    ) : this(
        api = api,
        sessionProvider = sessionProvider,
        sessionRefresher = if (api == null) ({ snapshot -> DefaultSessionRefreshCoordinator.refresh(snapshot) }) else null,
        nowMillisProvider = { System.currentTimeMillis() },
        internalMarker = true
    )

    internal constructor(
        api: TransactionApi?,
        sessionProvider: () -> AuthSessionSnapshot?,
        sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
        nowMillisProvider: () -> Long = { System.currentTimeMillis() }
    ) : this(api, sessionProvider, sessionRefresher, nowMillisProvider, true)
    private val _mutationEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 64)
    val mutationEvents: SharedFlow<Unit> = _mutationEvents.asSharedFlow()

    fun notifyMutation() {
        _mutationEvents.tryEmit(Unit)
        Companion.notifyMutation()
    }

    companion object {
        private val _globalMutationEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 64)
        val globalMutationEvents: SharedFlow<Unit> = _globalMutationEvents.asSharedFlow()

        fun notifyMutation() {
            _globalMutationEvents.tryEmit(Unit)
        }
    }

    private val api by lazy { api ?: ApiClient.transactionApi }
    private val mutex = Mutex()
    private class Stored(val owner: AuthSessionSnapshot?, val result: RemoteTransactionState)
    private var stored by mutableStateOf(Stored(null, RemoteTransactionState.Idle))

    // Guard the observable getter as well as in-flight responses. A logout/login cannot
    // expose an old Success, even before the next fetch (including same-user re-login).
    val state: RemoteTransactionState
        get() {
            val current = sessionProvider()
            val saved = stored
            return when {
                current == null -> RemoteTransactionState.AuthenticationRequired
                !current.sameLogin(saved.owner) -> RemoteTransactionState.Idle
                else -> saved.result
            }
        }

    private sealed interface CallOutcome<out T> {
        data class Responded<T>(val response: Response<T>) : CallOutcome<T>
        data object AuthenticationRequired : CallOutcome<Nothing>
        data object SessionChanged : CallOutcome<Nothing>
        data object NetworkError : CallOutcome<Nothing>
        data class ServerError(val statusCode: Int) : CallOutcome<Nothing>
    }

    private suspend fun <T> executeWithSingleRefresh(
        owner: AuthSessionSnapshot,
        call: suspend (authorization: String) -> Response<T>
    ): CallOutcome<T> {
        var activeOwner = owner
        if (activeOwner.isAccessExpired(nowMillisProvider())) {
            val refresher = sessionRefresher
            if (refresher == null || !activeOwner.hasRefreshToken()) {
                return CallOutcome.AuthenticationRequired
            }
            when (val refreshed = refresher(activeOwner)) {
                is SessionRefreshResult.Refreshed -> {
                    if (!refreshed.snapshot.sameLogin(owner) || sessionProvider()?.sameLogin(owner) != true) {
                        return CallOutcome.SessionChanged
                    }
                    activeOwner = refreshed.snapshot
                }
                SessionRefreshResult.SessionChanged -> return CallOutcome.SessionChanged
                SessionRefreshResult.AuthenticationRequired -> return CallOutcome.AuthenticationRequired
                SessionRefreshResult.NetworkError -> return CallOutcome.NetworkError
                is SessionRefreshResult.ServerError -> return CallOutcome.ServerError(refreshed.statusCode)
            }
        }

        val first = call("Bearer " + activeOwner.accessToken)
        if (sessionProvider()?.sameLogin(owner) != true) {
            first.errorBody()?.close()
            return CallOutcome.SessionChanged
        }

        if (first.code() != 401) {
            return CallOutcome.Responded(first)
        }

        // 401: allow at most ONE refresh + ONE retry for the same login; never loop.
        val refresher = sessionRefresher
        if (refresher == null || !activeOwner.hasRefreshToken()) {
            return CallOutcome.Responded(first)
        }
        first.errorBody()?.close()

        val refreshedOwner = when (val refreshed = refresher(activeOwner)) {
            is SessionRefreshResult.Refreshed -> {
                if (!refreshed.snapshot.sameLogin(owner) || sessionProvider()?.sameLogin(owner) != true) {
                    return CallOutcome.SessionChanged
                }
                refreshed.snapshot
            }
            SessionRefreshResult.SessionChanged -> return CallOutcome.SessionChanged
            SessionRefreshResult.AuthenticationRequired -> return CallOutcome.AuthenticationRequired
            SessionRefreshResult.NetworkError -> return CallOutcome.NetworkError
            is SessionRefreshResult.ServerError -> return CallOutcome.ServerError(refreshed.statusCode)
        }

        val retry = call("Bearer " + refreshedOwner.accessToken)
        if (sessionProvider()?.sameLogin(owner) != true) {
            retry.errorBody()?.close()
            return CallOutcome.SessionChanged
        }
        return CallOutcome.Responded(retry)
    }

    suspend fun load(): RemoteTransactionState = mutex.withLock {
        val owner = sessionProvider() ?: return@withLock RemoteTransactionState.AuthenticationRequired
        stored = Stored(owner, RemoteTransactionState.Loading)
        val result = try {
            when (val outcome = executeWithSingleRefresh(owner) { auth -> api.getTransactions(auth) }) {
                CallOutcome.AuthenticationRequired -> RemoteTransactionState.AuthenticationRequired
                CallOutcome.SessionChanged -> {
                    stored = Stored(null, RemoteTransactionState.Idle)
                    return@withLock RemoteTransactionState.SessionChanged
                }
                CallOutcome.NetworkError -> RemoteTransactionState.NetworkError
                is CallOutcome.ServerError -> RemoteTransactionState.ServerError(outcome.statusCode)
                is CallOutcome.Responded -> {
                    val response = outcome.response
                    if (response.code() == 200) {
                        val body = response.body()
                        if (body == null) RemoteTransactionState.InvalidResponse
                        else RemoteTransactionState.Success(body.map { it.toRemoteTransaction() })
                    } else {
                        response.errorBody()?.close()
                        when (response.code()) {
                            401 -> RemoteTransactionState.AuthenticationRequired
                            403 -> RemoteTransactionState.Forbidden
                            else -> RemoteTransactionState.ServerError(response.code())
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            stored = Stored(null, RemoteTransactionState.Idle)
            throw cancelled
        } catch (_: IOException) {
            RemoteTransactionState.NetworkError
        } catch (_: Exception) {
            RemoteTransactionState.InvalidResponse
        }
        if (sessionProvider()?.sameLogin(owner) != true) {
            stored = Stored(null, RemoteTransactionState.Idle)
            return@withLock RemoteTransactionState.SessionChanged
        }
        stored = Stored(owner, result)
        result
    }

    suspend fun getTransactions(): TransactionOperationResult<List<RemoteTransaction>> {
        val owner = sessionProvider() ?: return TransactionOperationResult.AuthenticationRequired
        return try {
            when (val outcome = executeWithSingleRefresh(owner) { auth -> api.getTransactions(auth) }) {
                CallOutcome.AuthenticationRequired -> TransactionOperationResult.AuthenticationRequired
                CallOutcome.SessionChanged -> TransactionOperationResult.SessionChanged
                CallOutcome.NetworkError -> TransactionOperationResult.NetworkError
                is CallOutcome.ServerError -> TransactionOperationResult.ServerError(outcome.statusCode)
                is CallOutcome.Responded -> {
                    val response = outcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body()
                            if (body == null) TransactionOperationResult.InvalidResponse
                            else TransactionOperationResult.Success(body.map { it.toRemoteTransaction() })
                        }
                        401 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.Forbidden
                        }
                        else -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.ServerError(response.code())
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            TransactionOperationResult.NetworkError
        } catch (_: Exception) {
            TransactionOperationResult.InvalidResponse
        }
    }

    suspend fun getTransaction(id: Long): TransactionOperationResult<RemoteTransaction> {
        if (id <= 0) return TransactionOperationResult.NotFound
        val owner = sessionProvider() ?: return TransactionOperationResult.AuthenticationRequired
        return try {
            when (val outcome = executeWithSingleRefresh(owner) { auth -> api.getTransaction(auth, id) }) {
                CallOutcome.AuthenticationRequired -> TransactionOperationResult.AuthenticationRequired
                CallOutcome.SessionChanged -> TransactionOperationResult.SessionChanged
                CallOutcome.NetworkError -> TransactionOperationResult.NetworkError
                is CallOutcome.ServerError -> TransactionOperationResult.ServerError(outcome.statusCode)
                is CallOutcome.Responded -> {
                    val response = outcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body()
                            if (body == null) TransactionOperationResult.InvalidResponse
                            else TransactionOperationResult.Success(body.toRemoteTransaction())
                        }
                        401 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.NotFound
                        }
                        400 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.ValidationError("Bad Request")
                        }
                        else -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.ServerError(response.code())
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            TransactionOperationResult.NetworkError
        } catch (_: Exception) {
            TransactionOperationResult.InvalidResponse
        }
    }

    suspend fun createTransaction(
        request: TransactionRequest,
        boundSession: AuthSessionSnapshot? = null
    ): TransactionOperationResult<RemoteTransaction> {
        val dto = try {
            request.toCreateDto()
        } catch (e: Exception) {
            return TransactionOperationResult.ValidationError(e.message)
        }
        val current = sessionProvider() ?: return TransactionOperationResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) return TransactionOperationResult.SessionChanged
        val owner = boundSession ?: current
        return try {
            when (val outcome = executeWithSingleRefresh(owner) { auth -> api.createTransaction(auth, dto) }) {
                CallOutcome.AuthenticationRequired -> TransactionOperationResult.AuthenticationRequired
                CallOutcome.SessionChanged -> TransactionOperationResult.SessionChanged
                CallOutcome.NetworkError -> TransactionOperationResult.NetworkError
                is CallOutcome.ServerError -> TransactionOperationResult.ServerError(outcome.statusCode)
                is CallOutcome.Responded -> {
                    val response = outcome.response
                    when (response.code()) {
                        200, 201 -> {
                            val body = response.body()
                            if (body == null) {
                                TransactionOperationResult.InvalidResponse
                            } else {
                                notifyMutation()
                                TransactionOperationResult.Success(body.toRemoteTransaction())
                            }
                        }
                        400 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.ValidationError("Validation error")
                        }
                        401 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.NotFound
                        }
                        else -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.ServerError(response.code())
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            TransactionOperationResult.NetworkError
        } catch (_: Exception) {
            TransactionOperationResult.InvalidResponse
        }
    }

    suspend fun updateTransaction(
        id: Long,
        request: TransactionRequest,
        boundSession: AuthSessionSnapshot? = null
    ): TransactionOperationResult<RemoteTransaction> {
        if (id <= 0) return TransactionOperationResult.NotFound
        val dto = try {
            request.toUpdateDto()
        } catch (e: Exception) {
            return TransactionOperationResult.ValidationError(e.message)
        }
        val current = sessionProvider() ?: return TransactionOperationResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) return TransactionOperationResult.SessionChanged
        val owner = boundSession ?: current
        return try {
            when (val outcome = executeWithSingleRefresh(owner) { auth -> api.updateTransaction(auth, id, dto) }) {
                CallOutcome.AuthenticationRequired -> TransactionOperationResult.AuthenticationRequired
                CallOutcome.SessionChanged -> TransactionOperationResult.SessionChanged
                CallOutcome.NetworkError -> TransactionOperationResult.NetworkError
                is CallOutcome.ServerError -> TransactionOperationResult.ServerError(outcome.statusCode)
                is CallOutcome.Responded -> {
                    val response = outcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body()
                            if (body == null) {
                                TransactionOperationResult.InvalidResponse
                            } else {
                                notifyMutation()
                                TransactionOperationResult.Success(body.toRemoteTransaction())
                            }
                        }
                        400 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.ValidationError("Validation error or non-manual transaction")
                        }
                        401 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.NotFound
                        }
                        else -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.ServerError(response.code())
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            TransactionOperationResult.NetworkError
        } catch (_: Exception) {
            TransactionOperationResult.InvalidResponse
        }
    }

    suspend fun deleteTransaction(
        id: Long,
        boundSession: AuthSessionSnapshot? = null
    ): TransactionOperationResult<Unit> {
        if (id <= 0) return TransactionOperationResult.NotFound
        val current = sessionProvider() ?: return TransactionOperationResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) return TransactionOperationResult.SessionChanged
        val owner = boundSession ?: current
        return try {
            when (val outcome = executeWithSingleRefresh(owner) { auth -> api.deleteTransaction(auth, id) }) {
                CallOutcome.AuthenticationRequired -> TransactionOperationResult.AuthenticationRequired
                CallOutcome.SessionChanged -> TransactionOperationResult.SessionChanged
                CallOutcome.NetworkError -> TransactionOperationResult.NetworkError
                is CallOutcome.ServerError -> TransactionOperationResult.ServerError(outcome.statusCode)
                is CallOutcome.Responded -> {
                    val response = outcome.response
                    when (response.code()) {
                        200, 204 -> {
                            notifyMutation()
                            TransactionOperationResult.Success(Unit)
                        }
                        401 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.NotFound
                        }
                        else -> {
                            response.errorBody()?.close()
                            TransactionOperationResult.ServerError(response.code())
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            TransactionOperationResult.NetworkError
        } catch (_: Exception) {
            TransactionOperationResult.InvalidResponse
        }
    }
}

private val apiDateFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss")
    .withResolverStyle(ResolverStyle.STRICT)

fun TransactionDto.toRemoteTransaction(): RemoteTransaction {
    val id = requireNotNull(transactionId).also { require(it > 0) }
    categoryId?.let { require(it > 0) }
    val type = requireNotNull(transactionType).also { require(it in setOf("INCOME", "EXPENSE")) }
    val name = requireNotNull(title).also { require(it.isNotBlank()) }
    val value = requireNotNull(amount).also {
        require(it.signum() > 0 && it <= BigDecimal("9999999999999.99"))
        it.setScale(2, java.math.RoundingMode.UNNECESSARY)
    }
    sourceType?.let { require(it in setOf("MANUAL", "PRODUCT_SCAN", "RECEIPT_SCAN", "BASKET_SCAN", "BARCODE_SCAN")) }
    return RemoteTransaction(id, categoryId, type, name, value, merchantName,
        LocalDateTime.parse(requireNotNull(transactionDate), apiDateFormat), note, sourceType,
        items.orEmpty(), itemTotalWarning, receiptBreakdown)
}

private fun TransactionRequest.toCreateDto(): CreateTransactionDto {
    require(transactionType in setOf("INCOME", "EXPENSE")) { "Invalid transaction type" }
    require(title.isNotBlank() && title.length <= 180) { "Title must contain 1 to 180 characters" }
    require(amount.signum() > 0 && amount <= BigDecimal("9999999999999.99")) { "Invalid amount" }
    val normalizedAmount = amount.setScale(2, java.math.RoundingMode.UNNECESSARY)
    categoryId?.let { require(it > 0) { "Category ID must be positive" } }
    note?.let { require(it.length <= 255) { "Note must not exceed 255 characters" } }
    return CreateTransactionDto(
        transactionType = transactionType,
        title = title.trim(),
        amount = normalizedAmount,
        transactionDate = transactionDate.format(apiDateFormat),
        categoryId = categoryId,
        note = note?.takeIf { it.isNotBlank() }
    )
}

private fun TransactionRequest.toUpdateDto(): UpdateTransactionDto {
    require(transactionType in setOf("INCOME", "EXPENSE")) { "Invalid transaction type" }
    require(title.isNotBlank() && title.length <= 180) { "Title must contain 1 to 180 characters" }
    require(amount.signum() > 0 && amount <= BigDecimal("9999999999999.99")) { "Invalid amount" }
    val normalizedAmount = amount.setScale(2, java.math.RoundingMode.UNNECESSARY)
    categoryId?.let { require(it > 0) { "Category ID must be positive" } }
    note?.let { require(it.length <= 255) { "Note must not exceed 255 characters" } }
    return UpdateTransactionDto(
        transactionType = transactionType,
        title = title.trim(),
        amount = normalizedAmount,
        transactionDate = transactionDate.format(apiDateFormat),
        categoryId = categoryId,
        note = note?.takeIf { it.isNotBlank() }
    )
}
