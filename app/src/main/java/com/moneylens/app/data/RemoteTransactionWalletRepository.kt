package com.moneylens.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.JsonParser
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.auth.DefaultSessionRefreshCoordinator
import com.moneylens.app.data.auth.SessionRefreshResult
import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.finance.AssignTransactionWalletRequestDto
import com.moneylens.app.data.remote.finance.TransactionWalletApi
import com.moneylens.app.data.remote.finance.TransactionWalletDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.ResponseBody
import retrofit2.Response
import java.io.IOException
import java.time.Instant

enum class AssignmentMutationAction {
    ASSIGN,
    UNASSIGN
}

data class RemoteTransactionWalletAssignment(
    val transactionId: Long,
    val assigned: Boolean,
    val walletId: Long?,
    val walletName: String?,
    val walletKind: RemoteWalletKind?,
    val walletActive: Boolean?,
    val walletArchived: Boolean?,
    val assignedAt: Instant?,
    val updatedAt: Instant?
)

sealed interface TransactionWalletResult<out T> {
    data class Success<T>(val data: T) : TransactionWalletResult<T>
    data object AuthenticationRequired : TransactionWalletResult<Nothing>
    data object Forbidden : TransactionWalletResult<Nothing>
    data object NotFound : TransactionWalletResult<Nothing>
    data class ValidationError(val message: String? = null) : TransactionWalletResult<Nothing>
    data class Conflict(val message: String? = null) : TransactionWalletResult<Nothing>
    data class ServerError(val statusCode: Int) : TransactionWalletResult<Nothing>
    data object NetworkError : TransactionWalletResult<Nothing>
    data class UncertainMutationTimeout(
        val action: AssignmentMutationAction,
        val message: String
    ) : TransactionWalletResult<Nothing>
    data class PostMutationReloadFailed(
        val mutationSucceeded: Boolean,
        val action: AssignmentMutationAction,
        val reloadFailure: TransactionWalletResult<Nothing>
    ) : TransactionWalletResult<Nothing>
    data object InvalidResponse : TransactionWalletResult<Nothing>
    data object SessionChanged : TransactionWalletResult<Nothing>
}

sealed interface RemoteTransactionWalletState {
    data object Idle : RemoteTransactionWalletState
    data object Loading : RemoteTransactionWalletState
    data class Success(val assignment: RemoteTransactionWalletAssignment) : RemoteTransactionWalletState
    data object AuthenticationRequired : RemoteTransactionWalletState
    data object Forbidden : RemoteTransactionWalletState
    data object NotFound : RemoteTransactionWalletState
    data class ServerError(val statusCode: Int) : RemoteTransactionWalletState
    data object NetworkError : RemoteTransactionWalletState
    data object InvalidResponse : RemoteTransactionWalletState
    data object SessionChanged : RemoteTransactionWalletState
}

/**
 * Authenticated repository for remote Transaction–Wallet Assignment (MVP-05E1C).
 * - Strictly isolates local FinanceStore and TransactionStore (never reads or mutates them).
 * - Never auto-retries financial mutations (PUT / DELETE) on network failure, timeout, or 401/5xx.
 * - Pre-refreshes expired access tokens before sending mutations; bounds 401 refresh-and-retry to GET only.
 * - Always executes canonical GET reload after successful PUT/DELETE and invalidates remote wallet balances.
 * - Binds every call to the initiating AuthSessionSnapshot loginId and discards stale responses on logout/switch.
 */
class RemoteTransactionWalletRepository private constructor(
    api: TransactionWalletApi?,
    private val sessionProvider: () -> AuthSessionSnapshot?,
    private val sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
    private val nowMillisProvider: () -> Long,
    private val onBalancesInvalidated: ((Long?) -> Unit)?,
    @Suppress("UNUSED_PARAMETER") internalMarker: Boolean
) {
    @JvmOverloads
    constructor(
        api: TransactionWalletApi? = null,
        sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() }
    ) : this(
        api = api,
        sessionProvider = sessionProvider,
        sessionRefresher = if (api == null) ({ snapshot -> DefaultSessionRefreshCoordinator.refresh(snapshot) }) else null,
        nowMillisProvider = { System.currentTimeMillis() },
        onBalancesInvalidated = null,
        internalMarker = true
    )

    internal constructor(
        api: TransactionWalletApi?,
        sessionProvider: () -> AuthSessionSnapshot?,
        sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
        nowMillisProvider: () -> Long = { System.currentTimeMillis() },
        onBalancesInvalidated: ((Long?) -> Unit)? = null
    ) : this(api, sessionProvider, sessionRefresher, nowMillisProvider, onBalancesInvalidated, true)

    private val api by lazy { api ?: ApiClient.transactionWalletApi }
    private val mutex = Mutex()

    private class Stored(val owner: AuthSessionSnapshot?, val result: RemoteTransactionWalletState)
    private var stored by mutableStateOf(Stored(null, RemoteTransactionWalletState.Idle))

    val state: RemoteTransactionWalletState
        get() {
            val current = sessionProvider()
            val saved = stored
            return when {
                current == null -> RemoteTransactionWalletState.AuthenticationRequired
                !current.sameLogin(saved.owner) -> RemoteTransactionWalletState.Idle
                else -> saved.result
            }
        }

    fun clearInMemoryState() {
        stored = Stored(null, RemoteTransactionWalletState.Idle)
    }

    private sealed interface ActiveSessionResolution {
        data class Ready(val snapshot: AuthSessionSnapshot) : ActiveSessionResolution
        data object AuthenticationRequired : ActiveSessionResolution
        data object SessionChanged : ActiveSessionResolution
        data object NetworkError : ActiveSessionResolution
        data class ServerError(val statusCode: Int) : ActiveSessionResolution
    }

    private sealed interface GetCallOutcome<out T> {
        data class Responded<T>(val response: Response<T>) : GetCallOutcome<T>
        data object AuthenticationRequired : GetCallOutcome<Nothing>
        data object SessionChanged : GetCallOutcome<Nothing>
        data object NetworkError : GetCallOutcome<Nothing>
        data class ServerError(val statusCode: Int) : GetCallOutcome<Nothing>
    }

    private suspend fun resolveActiveSession(originalOwner: AuthSessionSnapshot): ActiveSessionResolution {
        val current = sessionProvider() ?: return ActiveSessionResolution.SessionChanged
        if (!current.sameLogin(originalOwner)) {
            return ActiveSessionResolution.SessionChanged
        }
        if (!current.isAccessExpired(nowMillisProvider())) {
            return ActiveSessionResolution.Ready(current)
        }
        val refresher = sessionRefresher
        if (refresher == null || !current.hasRefreshToken()) {
            return ActiveSessionResolution.AuthenticationRequired
        }
        return when (val refreshed = refresher(current)) {
            is SessionRefreshResult.Refreshed -> {
                if (!refreshed.snapshot.sameLogin(originalOwner) ||
                    sessionProvider()?.sameLogin(originalOwner) != true
                ) {
                    ActiveSessionResolution.SessionChanged
                } else {
                    ActiveSessionResolution.Ready(refreshed.snapshot)
                }
            }
            SessionRefreshResult.SessionChanged -> ActiveSessionResolution.SessionChanged
            SessionRefreshResult.AuthenticationRequired -> ActiveSessionResolution.AuthenticationRequired
            SessionRefreshResult.NetworkError -> ActiveSessionResolution.NetworkError
            is SessionRefreshResult.ServerError -> ActiveSessionResolution.ServerError(refreshed.statusCode)
        }
    }

    private suspend fun <T> executeGetWithSingleRefresh(
        originalOwner: AuthSessionSnapshot,
        call: suspend (authorization: String) -> Response<T>
    ): GetCallOutcome<T> {
        val activeOwner = when (val resolved = resolveActiveSession(originalOwner)) {
            is ActiveSessionResolution.Ready -> resolved.snapshot
            ActiveSessionResolution.AuthenticationRequired -> return GetCallOutcome.AuthenticationRequired
            ActiveSessionResolution.SessionChanged -> return GetCallOutcome.SessionChanged
            ActiveSessionResolution.NetworkError -> return GetCallOutcome.NetworkError
            is ActiveSessionResolution.ServerError -> return GetCallOutcome.ServerError(resolved.statusCode)
        }

        val first = call("Bearer " + activeOwner.accessToken)
        if (sessionProvider()?.sameLogin(originalOwner) != true) {
            first.errorBody()?.close()
            return GetCallOutcome.SessionChanged
        }

        if (first.code() != 401) {
            return GetCallOutcome.Responded(first)
        }

        // 401 on GET: allow at most ONE refresh + ONE GET retry for the same login.
        val refresher = sessionRefresher
        if (refresher == null || !activeOwner.hasRefreshToken()) {
            return GetCallOutcome.Responded(first)
        }
        first.errorBody()?.close()

        val refreshedOwner = when (val refreshed = refresher(activeOwner)) {
            is SessionRefreshResult.Refreshed -> {
                if (!refreshed.snapshot.sameLogin(originalOwner) ||
                    sessionProvider()?.sameLogin(originalOwner) != true
                ) {
                    return GetCallOutcome.SessionChanged
                }
                refreshed.snapshot
            }
            SessionRefreshResult.SessionChanged -> return GetCallOutcome.SessionChanged
            SessionRefreshResult.AuthenticationRequired -> return GetCallOutcome.AuthenticationRequired
            SessionRefreshResult.NetworkError -> return GetCallOutcome.NetworkError
            is SessionRefreshResult.ServerError -> return GetCallOutcome.ServerError(refreshed.statusCode)
        }

        val retry = call("Bearer " + refreshedOwner.accessToken)
        if (sessionProvider()?.sameLogin(originalOwner) != true) {
            retry.errorBody()?.close()
            return GetCallOutcome.SessionChanged
        }
        return GetCallOutcome.Responded(retry)
    }

    suspend fun getAssignment(
        transactionId: Long,
        boundSession: AuthSessionSnapshot? = null
    ): TransactionWalletResult<RemoteTransactionWalletAssignment> = mutex.withLock {
        if (transactionId <= 0L) {
            return@withLock TransactionWalletResult.NotFound
        }
        val current = sessionProvider() ?: return@withLock TransactionWalletResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteTransactionWalletState.Idle)
            return@withLock TransactionWalletResult.SessionChanged
        }
        val owner = boundSession ?: current
        stored = Stored(owner, RemoteTransactionWalletState.Loading)

        val result = getAssignmentInternal(owner, transactionId)
        commitStoredAssignmentState(owner, result)
        result
    }

    private suspend fun getAssignmentInternal(
        owner: AuthSessionSnapshot,
        transactionId: Long
    ): TransactionWalletResult<RemoteTransactionWalletAssignment> {
        return try {
            when (val outcome = executeGetWithSingleRefresh(owner) { auth ->
                api.getTransactionWallet(authorization = auth, transactionId = transactionId)
            }) {
                GetCallOutcome.AuthenticationRequired -> TransactionWalletResult.AuthenticationRequired
                GetCallOutcome.SessionChanged -> TransactionWalletResult.SessionChanged
                GetCallOutcome.NetworkError -> TransactionWalletResult.NetworkError
                is GetCallOutcome.ServerError -> TransactionWalletResult.ServerError(outcome.statusCode)
                is GetCallOutcome.Responded -> {
                    val response = outcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body()
                            if (body == null) {
                                TransactionWalletResult.InvalidResponse
                            } else {
                                TransactionWalletResult.Success(
                                    body.toRemoteAssignment(expectedTransactionId = transactionId)
                                )
                            }
                        }
                        400 -> {
                            val msg = parseSafeErrorMessage(response.errorBody())
                            TransactionWalletResult.ValidationError(msg)
                        }
                        401 -> {
                            response.errorBody()?.close()
                            TransactionWalletResult.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            TransactionWalletResult.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            TransactionWalletResult.NotFound
                        }
                        else -> {
                            response.errorBody()?.close()
                            TransactionWalletResult.ServerError(response.code())
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            stored = Stored(null, RemoteTransactionWalletState.Idle)
            throw cancelled
        } catch (_: IOException) {
            TransactionWalletResult.NetworkError
        } catch (_: Exception) {
            TransactionWalletResult.InvalidResponse
        }
    }

    /**
     * Explicitly assigns or reassigns [walletId] to [transactionId] via PUT.
     * - Never auto-retries PUT after network timeout/IOException/5xx/401.
     * - Pre-checks expired token before PUT is sent.
     * - Verifies PUT DTO, invalidates remote wallet balances, and reloads canonical GET state.
     */
    suspend fun assignWallet(
        transactionId: Long,
        walletId: Long,
        boundSession: AuthSessionSnapshot? = null
    ): TransactionWalletResult<RemoteTransactionWalletAssignment> = mutex.withLock {
        if (transactionId <= 0L) {
            return@withLock TransactionWalletResult.NotFound
        }
        if (walletId <= 0L) {
            return@withLock TransactionWalletResult.ValidationError("Mã ví không hợp lệ.")
        }
        val current = sessionProvider() ?: return@withLock TransactionWalletResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteTransactionWalletState.Idle)
            return@withLock TransactionWalletResult.SessionChanged
        }
        val owner = boundSession ?: current

        val activeOwner = when (val resolved = resolveActiveSession(owner)) {
            is ActiveSessionResolution.Ready -> resolved.snapshot
            ActiveSessionResolution.AuthenticationRequired -> {
                return@withLock TransactionWalletResult.AuthenticationRequired
            }
            ActiveSessionResolution.SessionChanged -> {
                stored = Stored(null, RemoteTransactionWalletState.Idle)
                return@withLock TransactionWalletResult.SessionChanged
            }
            ActiveSessionResolution.NetworkError -> {
                return@withLock TransactionWalletResult.NetworkError
            }
            is ActiveSessionResolution.ServerError -> {
                return@withLock TransactionWalletResult.ServerError(resolved.statusCode)
            }
        }

        val putResponse = try {
            api.assignTransactionWallet(
                authorization = "Bearer " + activeOwner.accessToken,
                transactionId = transactionId,
                request = AssignTransactionWalletRequestDto(walletId = walletId)
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteTransactionWalletState.Idle)
                return@withLock TransactionWalletResult.SessionChanged
            }
            return@withLock TransactionWalletResult.UncertainMutationTimeout(
                action = AssignmentMutationAction.ASSIGN,
                message = "Mất kết nối hoặc hết thời gian chờ khi gắn ví. Không rõ máy chủ đã lưu hay chưa — không tự động gửi lại."
            )
        } catch (_: Exception) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteTransactionWalletState.Idle)
                return@withLock TransactionWalletResult.SessionChanged
            }
            return@withLock TransactionWalletResult.InvalidResponse
        }

        if (sessionProvider()?.sameLogin(owner) != true) {
            putResponse.errorBody()?.close()
            stored = Stored(null, RemoteTransactionWalletState.Idle)
            return@withLock TransactionWalletResult.SessionChanged
        }

        when (putResponse.code()) {
            200 -> {
                val body = putResponse.body() ?: return@withLock TransactionWalletResult.InvalidResponse
                val validatedPut = try {
                    body.toRemoteAssignment(
                        expectedTransactionId = transactionId,
                        expectedAssignedWalletId = walletId
                    )
                } catch (_: Exception) {
                    return@withLock TransactionWalletResult.InvalidResponse
                }
                if (!validatedPut.assigned || validatedPut.walletId != walletId) {
                    return@withLock TransactionWalletResult.InvalidResponse
                }

                // Server committed assignment; invalidate remote wallet balances for this session.
                invalidateBalances(owner.loginId)

                val reloadResult = getAssignmentInternal(owner, transactionId)
                if (sessionProvider()?.sameLogin(owner) != true) {
                    stored = Stored(null, RemoteTransactionWalletState.Idle)
                    return@withLock TransactionWalletResult.SessionChanged
                }
                when (reloadResult) {
                    is TransactionWalletResult.Success -> {
                        val canonical = reloadResult.data
                        if (!canonical.assigned || canonical.walletId != walletId) {
                            return@withLock TransactionWalletResult.InvalidResponse
                        }
                        commitStoredAssignmentState(owner, reloadResult)
                        reloadResult
                    }
                    TransactionWalletResult.SessionChanged -> {
                        stored = Stored(null, RemoteTransactionWalletState.Idle)
                        TransactionWalletResult.SessionChanged
                    }
                    else -> {
                        TransactionWalletResult.PostMutationReloadFailed(
                            mutationSucceeded = true,
                            action = AssignmentMutationAction.ASSIGN,
                            reloadFailure = reloadResult.asReloadFailure()
                        )
                    }
                }
            }
            400 -> {
                val msg = parseSafeErrorMessage(putResponse.errorBody())
                TransactionWalletResult.ValidationError(msg)
            }
            401 -> {
                putResponse.errorBody()?.close()
                TransactionWalletResult.AuthenticationRequired
            }
            403 -> {
                putResponse.errorBody()?.close()
                TransactionWalletResult.Forbidden
            }
            404 -> {
                putResponse.errorBody()?.close()
                TransactionWalletResult.NotFound
            }
            409 -> {
                val msg = parseSafeErrorMessage(putResponse.errorBody())
                TransactionWalletResult.Conflict(msg)
            }
            else -> {
                putResponse.errorBody()?.close()
                TransactionWalletResult.ServerError(putResponse.code())
            }
        }
    }

    /**
     * Explicitly unassigns any wallet from [transactionId] via DELETE.
     * - Never auto-retries DELETE after network timeout/IOException/5xx/401.
     * - Pre-checks expired token before DELETE is sent.
     * - Invalidates remote wallet balances and reloads canonical GET state after 204/200.
     */
    suspend fun unassignWallet(
        transactionId: Long,
        boundSession: AuthSessionSnapshot? = null
    ): TransactionWalletResult<RemoteTransactionWalletAssignment> = mutex.withLock {
        if (transactionId <= 0L) {
            return@withLock TransactionWalletResult.NotFound
        }
        val current = sessionProvider() ?: return@withLock TransactionWalletResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteTransactionWalletState.Idle)
            return@withLock TransactionWalletResult.SessionChanged
        }
        val owner = boundSession ?: current

        val activeOwner = when (val resolved = resolveActiveSession(owner)) {
            is ActiveSessionResolution.Ready -> resolved.snapshot
            ActiveSessionResolution.AuthenticationRequired -> {
                return@withLock TransactionWalletResult.AuthenticationRequired
            }
            ActiveSessionResolution.SessionChanged -> {
                stored = Stored(null, RemoteTransactionWalletState.Idle)
                return@withLock TransactionWalletResult.SessionChanged
            }
            ActiveSessionResolution.NetworkError -> {
                return@withLock TransactionWalletResult.NetworkError
            }
            is ActiveSessionResolution.ServerError -> {
                return@withLock TransactionWalletResult.ServerError(resolved.statusCode)
            }
        }

        val deleteResponse = try {
            api.unassignTransactionWallet(
                authorization = "Bearer " + activeOwner.accessToken,
                transactionId = transactionId
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteTransactionWalletState.Idle)
                return@withLock TransactionWalletResult.SessionChanged
            }
            return@withLock TransactionWalletResult.UncertainMutationTimeout(
                action = AssignmentMutationAction.UNASSIGN,
                message = "Mất kết nối hoặc hết thời gian chờ khi bỏ gắn ví. Không rõ máy chủ đã xử lý hay chưa — không tự động gửi lại."
            )
        } catch (_: Exception) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteTransactionWalletState.Idle)
                return@withLock TransactionWalletResult.SessionChanged
            }
            return@withLock TransactionWalletResult.InvalidResponse
        }

        if (sessionProvider()?.sameLogin(owner) != true) {
            deleteResponse.errorBody()?.close()
            stored = Stored(null, RemoteTransactionWalletState.Idle)
            return@withLock TransactionWalletResult.SessionChanged
        }

        when (deleteResponse.code()) {
            200, 204 -> {
                // Server committed unassignment; invalidate remote wallet balances for this session.
                invalidateBalances(owner.loginId)

                val reloadResult = getAssignmentInternal(owner, transactionId)
                if (sessionProvider()?.sameLogin(owner) != true) {
                    stored = Stored(null, RemoteTransactionWalletState.Idle)
                    return@withLock TransactionWalletResult.SessionChanged
                }
                when (reloadResult) {
                    is TransactionWalletResult.Success -> {
                        val canonical = reloadResult.data
                        if (canonical.assigned || canonical.walletId != null) {
                            return@withLock TransactionWalletResult.InvalidResponse
                        }
                        commitStoredAssignmentState(owner, reloadResult)
                        reloadResult
                    }
                    TransactionWalletResult.SessionChanged -> {
                        stored = Stored(null, RemoteTransactionWalletState.Idle)
                        TransactionWalletResult.SessionChanged
                    }
                    else -> {
                        TransactionWalletResult.PostMutationReloadFailed(
                            mutationSucceeded = true,
                            action = AssignmentMutationAction.UNASSIGN,
                            reloadFailure = reloadResult.asReloadFailure()
                        )
                    }
                }
            }
            400 -> {
                val msg = parseSafeErrorMessage(deleteResponse.errorBody())
                TransactionWalletResult.ValidationError(msg)
            }
            401 -> {
                deleteResponse.errorBody()?.close()
                TransactionWalletResult.AuthenticationRequired
            }
            403 -> {
                deleteResponse.errorBody()?.close()
                TransactionWalletResult.Forbidden
            }
            404 -> {
                deleteResponse.errorBody()?.close()
                TransactionWalletResult.NotFound
            }
            409 -> {
                val msg = parseSafeErrorMessage(deleteResponse.errorBody())
                TransactionWalletResult.Conflict(msg)
            }
            else -> {
                deleteResponse.errorBody()?.close()
                TransactionWalletResult.ServerError(deleteResponse.code())
            }
        }
    }

    private fun invalidateBalances(ownerLoginId: Long) {
        RemoteFinanceWalletRepository.invalidateRemoteBalances(ownerLoginId)
        onBalancesInvalidated?.invoke(ownerLoginId)
    }

    private fun commitStoredAssignmentState(
        owner: AuthSessionSnapshot,
        result: TransactionWalletResult<RemoteTransactionWalletAssignment>
    ) {
        if (sessionProvider()?.sameLogin(owner) != true) {
            stored = Stored(null, RemoteTransactionWalletState.Idle)
            return
        }
        val mapped = when (result) {
            is TransactionWalletResult.Success -> RemoteTransactionWalletState.Success(result.data)
            TransactionWalletResult.AuthenticationRequired -> RemoteTransactionWalletState.AuthenticationRequired
            TransactionWalletResult.Forbidden -> RemoteTransactionWalletState.Forbidden
            TransactionWalletResult.NotFound -> RemoteTransactionWalletState.NotFound
            is TransactionWalletResult.ValidationError -> RemoteTransactionWalletState.InvalidResponse
            is TransactionWalletResult.Conflict -> RemoteTransactionWalletState.InvalidResponse
            is TransactionWalletResult.ServerError -> RemoteTransactionWalletState.ServerError(result.statusCode)
            TransactionWalletResult.NetworkError -> RemoteTransactionWalletState.NetworkError
            is TransactionWalletResult.UncertainMutationTimeout -> RemoteTransactionWalletState.NetworkError
            is TransactionWalletResult.PostMutationReloadFailed -> RemoteTransactionWalletState.NetworkError
            TransactionWalletResult.InvalidResponse -> RemoteTransactionWalletState.InvalidResponse
            TransactionWalletResult.SessionChanged -> RemoteTransactionWalletState.SessionChanged
        }
        stored = Stored(owner, mapped)
    }
}

private fun TransactionWalletResult<RemoteTransactionWalletAssignment>.asReloadFailure(): TransactionWalletResult<Nothing> =
    when (this) {
        is TransactionWalletResult.Success -> TransactionWalletResult.InvalidResponse
        TransactionWalletResult.AuthenticationRequired -> TransactionWalletResult.AuthenticationRequired
        TransactionWalletResult.Forbidden -> TransactionWalletResult.Forbidden
        TransactionWalletResult.NotFound -> TransactionWalletResult.NotFound
        is TransactionWalletResult.ValidationError -> this
        is TransactionWalletResult.Conflict -> this
        is TransactionWalletResult.ServerError -> this
        TransactionWalletResult.NetworkError -> TransactionWalletResult.NetworkError
        is TransactionWalletResult.UncertainMutationTimeout -> this
        is TransactionWalletResult.PostMutationReloadFailed -> this
        TransactionWalletResult.InvalidResponse -> TransactionWalletResult.InvalidResponse
        TransactionWalletResult.SessionChanged -> TransactionWalletResult.SessionChanged
    }

private fun parseWalletKindStrict(raw: String?): RemoteWalletKind = when (raw) {
    "CASH" -> RemoteWalletKind.CASH
    "BANK" -> RemoteWalletKind.BANK
    "EWALLET" -> RemoteWalletKind.EWALLET
    else -> throw IllegalArgumentException("Invalid walletKind")
}

private fun parseOptionalInstantStrict(raw: String?): Instant? {
    if (raw == null) return null
    val trimmed = raw.trim()
    require(trimmed.isNotEmpty()) { "Timestamp must not be blank" }
    return Instant.parse(trimmed)
}

fun TransactionWalletDto.toRemoteAssignment(
    expectedTransactionId: Long,
    expectedAssignedWalletId: Long? = null
): RemoteTransactionWalletAssignment {
    val txId = requireNotNull(transactionId) { "transactionId is required" }
    require(txId > 0L && txId == expectedTransactionId) { "transactionId mismatch" }
    val isAssigned = requireNotNull(assigned) { "assigned flag is required" }

    return if (isAssigned) {
        val wId = requireNotNull(walletId) { "walletId is required when assigned=true" }
        require(wId > 0L) { "walletId must be positive" }
        if (expectedAssignedWalletId != null) {
            require(wId == expectedAssignedWalletId) { "Returned walletId does not match requested walletId" }
        }
        val cleanName = requireNotNull(walletName) { "walletName is required when assigned=true" }
            .trim()
            .also { require(it.isNotEmpty() && it.length <= 50) { "walletName length invalid" } }
        val kind = parseWalletKindStrict(walletKind)
        val active = requireNotNull(walletActive) { "walletActive is required when assigned=true" }
        val archived = requireNotNull(walletArchived) { "walletArchived is required when assigned=true" }
        require(active == !archived) { "walletActive and walletArchived mismatch" }

        RemoteTransactionWalletAssignment(
            transactionId = txId,
            assigned = true,
            walletId = wId,
            walletName = cleanName,
            walletKind = kind,
            walletActive = active,
            walletArchived = archived,
            assignedAt = parseOptionalInstantStrict(assignedAt),
            updatedAt = parseOptionalInstantStrict(updatedAt)
        )
    } else {
        require(
            walletId == null &&
                walletName == null &&
                walletKind == null &&
                walletActive == null &&
                walletArchived == null &&
                assignedAt == null &&
                updatedAt == null
        ) { "Unassigned transaction must have null wallet fields" }

        RemoteTransactionWalletAssignment(
            transactionId = txId,
            assigned = false,
            walletId = null,
            walletName = null,
            walletKind = null,
            walletActive = null,
            walletArchived = null,
            assignedAt = null,
            updatedAt = null
        )
    }
}

private fun parseSafeErrorMessage(errorBody: ResponseBody?): String? {
    if (errorBody == null) return null
    return try {
        errorBody.use { body ->
            val raw = body.string().trim()
            if (raw.isEmpty() || raw.length > 2048 || raw.startsWith("<")) return null
            val parsed = runCatching { JsonParser.parseString(raw) }.getOrNull()
            val msg = if (parsed != null && parsed.isJsonObject) {
                parsed.asJsonObject.get("message")
                    ?.takeIf { it.isJsonPrimitive }
                    ?.asString
                    ?.trim()
            } else {
                null
            }
            msg?.takeIf { it.isNotEmpty() && it.length <= 250 }
        }
    } catch (_: Exception) {
        null
    }
}
