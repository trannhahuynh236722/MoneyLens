package com.moneylens.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.stream.MalformedJsonException
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.auth.DefaultSessionRefreshCoordinator
import com.moneylens.app.data.auth.SessionRefreshResult
import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.finance.ArchiveWalletDto
import com.moneylens.app.data.remote.finance.CreateWalletDto
import com.moneylens.app.data.remote.finance.FinanceWalletApi
import com.moneylens.app.data.remote.finance.FinanceWalletBalanceDto
import com.moneylens.app.data.remote.finance.FinanceWalletBalancesSummaryDto
import com.moneylens.app.data.remote.finance.FinanceWalletDto
import com.moneylens.app.data.remote.finance.UpdateWalletDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.ResponseBody
import retrofit2.Response
import java.io.IOException
import java.math.BigDecimal
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

const val MAX_REMOTE_WALLET_NAME_LENGTH = 50
const val MAX_REMOTE_WALLET_ICON_KEY_LENGTH = 80
const val MAX_REMOTE_WALLET_OPENING_BALANCE_VND = 999_999_999_999_999L

val REMOTE_WALLET_ICON_OPTIONS = listOf(
    "wallet",
    "bag",
    "food",
    "home",
    "car",
    "game",
    "health",
    "study",
    "other"
)

fun newCanonicalWalletClientUuid(): String = UUID.randomUUID().toString().lowercase(Locale.ROOT)

enum class RemoteWalletKind(val label: String) {
    CASH("Tiền mặt"),
    BANK("Tài khoản ngân hàng"),
    EWALLET("Ví điện tử")
}

/**
 * Backend wallets are strictly user-owned (wallets.user_id NOT NULL); no system wallets exist on wire.
 */
enum class RemoteWalletOwnership {
    USER
}

enum class RemoteBalanceCalculationStatus {
    AVAILABLE,
    UNAVAILABLE_FRACTIONAL_AMOUNT,
    UNAVAILABLE_OVERFLOW
}

data class RemoteFinanceWallet(
    val walletId: Long,
    val ownership: RemoteWalletOwnership = RemoteWalletOwnership.USER,
    val clientUuid: String?,
    val name: String,
    val kind: RemoteWalletKind,
    val openingBalance: Long,
    val iconKey: String?,
    val defaultWallet: Boolean,
    val active: Boolean,
    val archived: Boolean,
    val createdAt: Instant?,
    val updatedAt: Instant?
)

data class RemoteWalletBalance(
    val walletId: Long,
    val name: String,
    val kind: RemoteWalletKind,
    val openingBalance: Long,
    val totalAssignedIncome: Long?,
    val totalAssignedExpense: Long?,
    val totalIncomingTransfers: Long?,
    val totalOutgoingTransfers: Long?,
    val currentBalance: Long?,
    val assignedTransactionCount: Long,
    val defaultWallet: Boolean,
    val active: Boolean,
    val archived: Boolean,
    val calculationStatus: RemoteBalanceCalculationStatus,
    val calculationMessage: String?
)

data class RemoteWalletBalancesSummary(
    val includeArchived: Boolean,
    val walletCount: Int,
    val unavailableWalletCount: Int,
    val totalOpeningBalance: Long?,
    val totalAssignedIncome: Long?,
    val totalAssignedExpense: Long?,
    val totalCurrentBalance: Long?,
    val calculationStatus: RemoteBalanceCalculationStatus,
    val calculationMessage: String?,
    val wallets: List<RemoteWalletBalance>
)

data class RemoteWalletWithBalance(
    val metadata: RemoteFinanceWallet,
    val balance: RemoteWalletBalance?
)

sealed interface RemoteBalanceUnavailableReason {
    data object NetworkError : RemoteBalanceUnavailableReason
    data class ServerError(val statusCode: Int) : RemoteBalanceUnavailableReason
    data object NotFound : RemoteBalanceUnavailableReason
    data class ValidationError(val message: String? = null) : RemoteBalanceUnavailableReason
    data object Conflict : RemoteBalanceUnavailableReason
    data object InconsistentSnapshot : RemoteBalanceUnavailableReason
}

sealed interface RemoteFinanceWalletState {
    data object Idle : RemoteFinanceWalletState
    data object Loading : RemoteFinanceWalletState
    data class Success(
        val items: List<RemoteWalletWithBalance>,
        val summary: RemoteWalletBalancesSummary
    ) : RemoteFinanceWalletState
    data class BalancesUnavailable(
        val wallets: List<RemoteFinanceWallet>,
        val reason: RemoteBalanceUnavailableReason
    ) : RemoteFinanceWalletState
    data object AuthenticationRequired : RemoteFinanceWalletState
    data object Forbidden : RemoteFinanceWalletState
    data object NotFound : RemoteFinanceWalletState
    data class ValidationError(val message: String? = null) : RemoteFinanceWalletState
    data object Conflict : RemoteFinanceWalletState
    data class ServerError(val statusCode: Int) : RemoteFinanceWalletState
    data object NetworkError : RemoteFinanceWalletState
    data object InvalidResponse : RemoteFinanceWalletState
    data object SessionChanged : RemoteFinanceWalletState
}

data class RemoteWalletMutationInput(
    val name: String,
    val kind: RemoteWalletKind,
    val openingBalance: Long,
    val iconKey: String? = "wallet",
    val defaultWallet: Boolean = false,
    val clientUuid: String? = null
)

sealed interface RemoteWalletMutationResult<out T> {
    data class Success<T>(
        val data: T,
        val idempotencyReplayed: Boolean = false
    ) : RemoteWalletMutationResult<T>
    data object AuthenticationRequired : RemoteWalletMutationResult<Nothing>
    data object SessionChanged : RemoteWalletMutationResult<Nothing>
    data class Forbidden(val message: String? = null) : RemoteWalletMutationResult<Nothing>
    data object NotFound : RemoteWalletMutationResult<Nothing>
    data class ValidationError(val message: String? = null) : RemoteWalletMutationResult<Nothing>
    data class Conflict(val message: String? = null) : RemoteWalletMutationResult<Nothing>
    data class RateLimited(val message: String? = null) : RemoteWalletMutationResult<Nothing>
    data class ServerError(val statusCode: Int, val message: String? = null) : RemoteWalletMutationResult<Nothing>
    data object NetworkError : RemoteWalletMutationResult<Nothing>
    data object InvalidResponse : RemoteWalletMutationResult<Nothing>
}

sealed interface RemoteWalletDetailResult {
    data class Success(val item: RemoteWalletWithBalance) : RemoteWalletDetailResult
    data class BalancesUnavailable(
        val wallet: RemoteFinanceWallet,
        val reason: RemoteBalanceUnavailableReason
    ) : RemoteWalletDetailResult
    data object AuthenticationRequired : RemoteWalletDetailResult
    data object Forbidden : RemoteWalletDetailResult
    data object NotFound : RemoteWalletDetailResult
    data class ValidationError(val message: String? = null) : RemoteWalletDetailResult
    data object Conflict : RemoteWalletDetailResult
    data class ServerError(val statusCode: Int) : RemoteWalletDetailResult
    data object NetworkError : RemoteWalletDetailResult
    data object InvalidResponse : RemoteWalletDetailResult
    data object SessionChanged : RemoteWalletDetailResult
}

/**
 * Authenticated remote Finance Wallet CRUD & Balance repository (/api/v1/finance/wallets).
 * - Completely separate from FinanceStore and TransactionStore.
 * - Never writes local state, never converts server Long IDs into local String IDs,
 *   never approximates fractional/overflowing balances as 0đ, and discards stale
 *   metadata or balances on logout or account switch.
 * - Mutations pre-refresh expired tokens at most once before sending and NEVER auto-retry.
 */
class RemoteFinanceWalletRepository private constructor(
    api: FinanceWalletApi?,
    private val sessionProvider: () -> AuthSessionSnapshot?,
    private val sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
    private val nowMillisProvider: () -> Long,
    @Suppress("UNUSED_PARAMETER") internalMarker: Boolean
) {
    @JvmOverloads
    constructor(
        api: FinanceWalletApi? = null,
        sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() }
    ) : this(
        api = api,
        sessionProvider = sessionProvider,
        sessionRefresher = if (api == null) ({ snapshot -> DefaultSessionRefreshCoordinator.refresh(snapshot) }) else null,
        nowMillisProvider = { System.currentTimeMillis() },
        internalMarker = true
    )

    internal constructor(
        api: FinanceWalletApi?,
        sessionProvider: () -> AuthSessionSnapshot?,
        sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
        nowMillisProvider: () -> Long = { System.currentTimeMillis() }
    ) : this(api, sessionProvider, sessionRefresher, nowMillisProvider, true)

    private val api by lazy { api ?: ApiClient.financeWalletApi }
    private val mutex = Mutex()

    data class BalanceInvalidationEvent(
        val ownerLoginId: Long?,
        val version: Long
    )

    companion object {
        private val invalidationVersion = AtomicLong(0L)
        private val _globalBalanceInvalidationEvents =
            MutableSharedFlow<BalanceInvalidationEvent>(extraBufferCapacity = 64)
        val globalBalanceInvalidationEvents: SharedFlow<BalanceInvalidationEvent> =
            _globalBalanceInvalidationEvents.asSharedFlow()

        fun currentInvalidationVersion(): Long = invalidationVersion.get()

        fun invalidateRemoteBalances(ownerLoginId: Long? = null) {
            val next = invalidationVersion.incrementAndGet()
            _globalBalanceInvalidationEvents.tryEmit(
                BalanceInvalidationEvent(ownerLoginId = ownerLoginId, version = next)
            )
        }
    }

    private class Stored(val owner: AuthSessionSnapshot?, val result: RemoteFinanceWalletState)
    private var stored by mutableStateOf(Stored(null, RemoteFinanceWalletState.Idle))

    val state: RemoteFinanceWalletState
        get() {
            val current = sessionProvider()
            val saved = stored
            return when {
                current == null -> RemoteFinanceWalletState.AuthenticationRequired
                !current.sameLogin(saved.owner) -> RemoteFinanceWalletState.Idle
                else -> saved.result
            }
        }

    fun clearInMemoryState() {
        stored = Stored(null, RemoteFinanceWalletState.Idle)
    }

    private sealed interface ActiveSessionResolution {
        data class Ready(val snapshot: AuthSessionSnapshot) : ActiveSessionResolution
        data object AuthenticationRequired : ActiveSessionResolution
        data object SessionChanged : ActiveSessionResolution
        data object NetworkError : ActiveSessionResolution
        data class ServerError(val statusCode: Int) : ActiveSessionResolution
    }

    private sealed interface CallOutcome<out T> {
        data class Responded<T>(val response: Response<T>) : CallOutcome<T>
        data object AuthenticationRequired : CallOutcome<Nothing>
        data object SessionChanged : CallOutcome<Nothing>
        data object NetworkError : CallOutcome<Nothing>
        data class ServerError(val statusCode: Int) : CallOutcome<Nothing>
    }

    private suspend fun resolveActiveSession(originalOwner: AuthSessionSnapshot): ActiveSessionResolution {
        val activeOwner = sessionProvider() ?: return ActiveSessionResolution.SessionChanged
        if (!activeOwner.sameLogin(originalOwner)) {
            return ActiveSessionResolution.SessionChanged
        }
        if (!activeOwner.isAccessExpired(nowMillisProvider())) {
            return ActiveSessionResolution.Ready(activeOwner)
        }
        val refresher = sessionRefresher
        if (refresher == null || !activeOwner.hasRefreshToken()) {
            return ActiveSessionResolution.AuthenticationRequired
        }
        return when (val refreshed = refresher(activeOwner)) {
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

    private suspend fun <T> executeWithSingleRefresh(
        originalOwner: AuthSessionSnapshot,
        call: suspend (authorization: String) -> Response<T>
    ): CallOutcome<T> {
        val activeOwner = when (val resolved = resolveActiveSession(originalOwner)) {
            is ActiveSessionResolution.Ready -> resolved.snapshot
            ActiveSessionResolution.AuthenticationRequired -> return CallOutcome.AuthenticationRequired
            ActiveSessionResolution.SessionChanged -> return CallOutcome.SessionChanged
            ActiveSessionResolution.NetworkError -> return CallOutcome.NetworkError
            is ActiveSessionResolution.ServerError -> return CallOutcome.ServerError(resolved.statusCode)
        }

        val first = call("Bearer " + activeOwner.accessToken)
        if (sessionProvider()?.sameLogin(originalOwner) != true) {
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
                if (!refreshed.snapshot.sameLogin(originalOwner) ||
                    sessionProvider()?.sameLogin(originalOwner) != true
                ) {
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
        if (sessionProvider()?.sameLogin(originalOwner) != true) {
            retry.errorBody()?.close()
            return CallOutcome.SessionChanged
        }
        return CallOutcome.Responded(retry)
    }

    /**
     * Loads remote wallet metadata (GET /api/v1/finance/wallets) and transactional balance summary
     * (GET /api/v1/finance/wallets/balances) bound to the initiating login session.
     * Both responses are validated strictly and cross-checked for snapshot consistency.
     */
    suspend fun load(includeArchived: Boolean = true): RemoteFinanceWalletState = mutex.withLock {
        val owner = sessionProvider() ?: return@withLock RemoteFinanceWalletState.AuthenticationRequired
        stored = Stored(owner, RemoteFinanceWalletState.Loading)

        val result = try {
            val metadataOutcome = executeWithSingleRefresh(owner) { auth ->
                api.getWallets(authorization = auth, includeArchived = includeArchived)
            }

            val wallets: List<RemoteFinanceWallet> = when (metadataOutcome) {
                CallOutcome.AuthenticationRequired -> {
                    return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.AuthenticationRequired)
                }
                CallOutcome.SessionChanged -> {
                    stored = Stored(null, RemoteFinanceWalletState.Idle)
                    return@withLock RemoteFinanceWalletState.SessionChanged
                }
                CallOutcome.NetworkError -> {
                    return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.NetworkError)
                }
                is CallOutcome.ServerError -> {
                    return@withLock commitOrSessionChanged(
                        owner,
                        RemoteFinanceWalletState.ServerError(metadataOutcome.statusCode)
                    )
                }
                is CallOutcome.Responded -> {
                    val response = metadataOutcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body()
                                ?: return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.InvalidResponse)
                            val mapped = body.map { it.toRemoteFinanceWallet() }
                            require(mapped.map { it.walletId }.distinct().size == mapped.size) {
                                "Duplicate walletId in wallet list"
                            }
                            if (!includeArchived) {
                                require(mapped.none { it.archived }) {
                                    "Unexpected archived wallet when includeArchived=false"
                                }
                            }
                            mapped
                        }
                        400 -> {
                            response.errorBody()?.close()
                            return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.ValidationError())
                        }
                        401 -> {
                            response.errorBody()?.close()
                            return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.AuthenticationRequired)
                        }
                        403 -> {
                            response.errorBody()?.close()
                            return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.Forbidden)
                        }
                        404 -> {
                            response.errorBody()?.close()
                            return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.NotFound)
                        }
                        409 -> {
                            response.errorBody()?.close()
                            return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.Conflict)
                        }
                        else -> {
                            response.errorBody()?.close()
                            return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.ServerError(response.code()))
                        }
                    }
                }
            }

            // Re-verify login identity before fetching aggregate balances so another user's balances are never requested/paired.
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteFinanceWalletState.Idle)
                return@withLock RemoteFinanceWalletState.SessionChanged
            }

            val balancesOutcome = executeWithSingleRefresh(owner) { auth ->
                api.getWalletBalances(authorization = auth, includeArchived = includeArchived)
            }

            when (balancesOutcome) {
                CallOutcome.AuthenticationRequired -> RemoteFinanceWalletState.AuthenticationRequired
                CallOutcome.SessionChanged -> {
                    stored = Stored(null, RemoteFinanceWalletState.Idle)
                    return@withLock RemoteFinanceWalletState.SessionChanged
                }
                CallOutcome.NetworkError -> RemoteFinanceWalletState.BalancesUnavailable(
                    wallets = wallets,
                    reason = RemoteBalanceUnavailableReason.NetworkError
                )
                is CallOutcome.ServerError -> RemoteFinanceWalletState.BalancesUnavailable(
                    wallets = wallets,
                    reason = RemoteBalanceUnavailableReason.ServerError(balancesOutcome.statusCode)
                )
                is CallOutcome.Responded -> {
                    val response = balancesOutcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body()
                            if (body == null) {
                                RemoteFinanceWalletState.InvalidResponse
                            } else {
                                val summary = body.toRemoteWalletBalancesSummary()
                                val paired = pairConsistentSnapshot(wallets, summary)
                                if (paired == null) {
                                    RemoteFinanceWalletState.BalancesUnavailable(
                                        wallets = wallets,
                                        reason = RemoteBalanceUnavailableReason.InconsistentSnapshot
                                    )
                                } else {
                                    RemoteFinanceWalletState.Success(
                                        items = paired,
                                        summary = summary
                                    )
                                }
                            }
                        }
                        400 -> {
                            response.errorBody()?.close()
                            RemoteFinanceWalletState.BalancesUnavailable(
                                wallets = wallets,
                                reason = RemoteBalanceUnavailableReason.ValidationError()
                            )
                        }
                        401 -> {
                            response.errorBody()?.close()
                            RemoteFinanceWalletState.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            RemoteFinanceWalletState.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            RemoteFinanceWalletState.BalancesUnavailable(
                                wallets = wallets,
                                reason = RemoteBalanceUnavailableReason.NotFound
                            )
                        }
                        409 -> {
                            response.errorBody()?.close()
                            RemoteFinanceWalletState.BalancesUnavailable(
                                wallets = wallets,
                                reason = RemoteBalanceUnavailableReason.Conflict
                            )
                        }
                        else -> {
                            response.errorBody()?.close()
                            RemoteFinanceWalletState.BalancesUnavailable(
                                wallets = wallets,
                                reason = RemoteBalanceUnavailableReason.ServerError(response.code())
                            )
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            stored = Stored(null, RemoteFinanceWalletState.Idle)
            throw cancelled
        } catch (_: IOException) {
            RemoteFinanceWalletState.NetworkError
        } catch (_: Exception) {
            RemoteFinanceWalletState.InvalidResponse
        }

        commitOrSessionChanged(owner, result)
    }

    /**
     * Reads a single remote wallet and its balance (GET /wallets/{walletId} + GET /wallets/{walletId}/balance)
     * using the same session isolation and monetary validation rules.
     */
    suspend fun loadSingleWallet(walletId: Long): RemoteFinanceWalletState = mutex.withLock {
        if (walletId <= 0L) return@withLock RemoteFinanceWalletState.NotFound
        val owner = sessionProvider() ?: return@withLock RemoteFinanceWalletState.AuthenticationRequired
        stored = Stored(owner, RemoteFinanceWalletState.Loading)

        val result = try {
            val walletOutcome = executeWithSingleRefresh(owner) { auth ->
                api.getWallet(authorization = auth, walletId = walletId)
            }
            val wallet = when (walletOutcome) {
                CallOutcome.AuthenticationRequired -> {
                    return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.AuthenticationRequired)
                }
                CallOutcome.SessionChanged -> {
                    stored = Stored(null, RemoteFinanceWalletState.Idle)
                    return@withLock RemoteFinanceWalletState.SessionChanged
                }
                CallOutcome.NetworkError -> {
                    return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.NetworkError)
                }
                is CallOutcome.ServerError -> {
                    return@withLock commitOrSessionChanged(
                        owner,
                        RemoteFinanceWalletState.ServerError(walletOutcome.statusCode)
                    )
                }
                is CallOutcome.Responded -> {
                    val response = walletOutcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body()
                                ?: return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.InvalidResponse)
                            val mapped = body.toRemoteFinanceWallet()
                            require(mapped.walletId == walletId) { "Mismatched walletId" }
                            mapped
                        }
                        400 -> {
                            response.errorBody()?.close()
                            return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.ValidationError())
                        }
                        401 -> {
                            response.errorBody()?.close()
                            return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.AuthenticationRequired)
                        }
                        403 -> {
                            response.errorBody()?.close()
                            return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.Forbidden)
                        }
                        404 -> {
                            response.errorBody()?.close()
                            return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.NotFound)
                        }
                        409 -> {
                            response.errorBody()?.close()
                            return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.Conflict)
                        }
                        else -> {
                            response.errorBody()?.close()
                            return@withLock commitOrSessionChanged(owner, RemoteFinanceWalletState.ServerError(response.code()))
                        }
                    }
                }
            }

            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteFinanceWalletState.Idle)
                return@withLock RemoteFinanceWalletState.SessionChanged
            }

            val balanceOutcome = executeWithSingleRefresh(owner) { auth ->
                api.getWalletBalance(authorization = auth, walletId = walletId)
            }
            when (balanceOutcome) {
                CallOutcome.AuthenticationRequired -> RemoteFinanceWalletState.AuthenticationRequired
                CallOutcome.SessionChanged -> {
                    stored = Stored(null, RemoteFinanceWalletState.Idle)
                    return@withLock RemoteFinanceWalletState.SessionChanged
                }
                CallOutcome.NetworkError -> RemoteFinanceWalletState.BalancesUnavailable(
                    wallets = listOf(wallet),
                    reason = RemoteBalanceUnavailableReason.NetworkError
                )
                is CallOutcome.ServerError -> RemoteFinanceWalletState.BalancesUnavailable(
                    wallets = listOf(wallet),
                    reason = RemoteBalanceUnavailableReason.ServerError(balanceOutcome.statusCode)
                )
                is CallOutcome.Responded -> {
                    val response = balanceOutcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body()
                            if (body == null) {
                                RemoteFinanceWalletState.InvalidResponse
                            } else {
                                val balance = body.toRemoteWalletBalance()
                                if (!metadataMatchesBalance(wallet, balance)) {
                                    RemoteFinanceWalletState.BalancesUnavailable(
                                        wallets = listOf(wallet),
                                        reason = RemoteBalanceUnavailableReason.InconsistentSnapshot
                                    )
                                } else {
                                    val summary = RemoteWalletBalancesSummary(
                                        includeArchived = true,
                                        walletCount = 1,
                                        unavailableWalletCount = if (balance.calculationStatus == RemoteBalanceCalculationStatus.AVAILABLE) 0 else 1,
                                        totalOpeningBalance = wallet.openingBalance,
                                        totalAssignedIncome = balance.totalAssignedIncome,
                                        totalAssignedExpense = balance.totalAssignedExpense,
                                        totalCurrentBalance = balance.currentBalance,
                                        calculationStatus = balance.calculationStatus,
                                        calculationMessage = balance.calculationMessage,
                                        wallets = listOf(balance)
                                    )
                                    RemoteFinanceWalletState.Success(
                                        items = listOf(RemoteWalletWithBalance(wallet, balance)),
                                        summary = summary
                                    )
                                }
                            }
                        }
                        400 -> {
                            response.errorBody()?.close()
                            RemoteFinanceWalletState.BalancesUnavailable(
                                wallets = listOf(wallet),
                                reason = RemoteBalanceUnavailableReason.ValidationError()
                            )
                        }
                        401 -> {
                            response.errorBody()?.close()
                            RemoteFinanceWalletState.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            RemoteFinanceWalletState.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            RemoteFinanceWalletState.BalancesUnavailable(
                                wallets = listOf(wallet),
                                reason = RemoteBalanceUnavailableReason.NotFound
                            )
                        }
                        409 -> {
                            response.errorBody()?.close()
                            RemoteFinanceWalletState.BalancesUnavailable(
                                wallets = listOf(wallet),
                                reason = RemoteBalanceUnavailableReason.Conflict
                            )
                        }
                        else -> {
                            response.errorBody()?.close()
                            RemoteFinanceWalletState.BalancesUnavailable(
                                wallets = listOf(wallet),
                                reason = RemoteBalanceUnavailableReason.ServerError(response.code())
                            )
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            stored = Stored(null, RemoteFinanceWalletState.Idle)
            throw cancelled
        } catch (_: IOException) {
            RemoteFinanceWalletState.NetworkError
        } catch (_: Exception) {
            RemoteFinanceWalletState.InvalidResponse
        }

        commitOrSessionChanged(owner, result)
    }

    /**
     * Fetches single wallet metadata & balance (GET /wallets/{walletId} + GET /wallets/{walletId}/balance)
     * without overwriting the list cache [state].
     */
    suspend fun fetchWalletDetail(
        walletId: Long,
        boundSession: AuthSessionSnapshot? = null
    ): RemoteWalletDetailResult = mutex.withLock {
        if (walletId <= 0L) return@withLock RemoteWalletDetailResult.NotFound
        val current = sessionProvider() ?: return@withLock RemoteWalletDetailResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteFinanceWalletState.Idle)
            return@withLock RemoteWalletDetailResult.SessionChanged
        }
        val owner = boundSession ?: current

        try {
            val walletOutcome = executeWithSingleRefresh(owner) { auth ->
                api.getWallet(authorization = auth, walletId = walletId)
            }
            val wallet = when (walletOutcome) {
                CallOutcome.AuthenticationRequired -> return@withLock RemoteWalletDetailResult.AuthenticationRequired
                CallOutcome.SessionChanged -> {
                    stored = Stored(null, RemoteFinanceWalletState.Idle)
                    return@withLock RemoteWalletDetailResult.SessionChanged
                }
                CallOutcome.NetworkError -> return@withLock RemoteWalletDetailResult.NetworkError
                is CallOutcome.ServerError -> return@withLock RemoteWalletDetailResult.ServerError(walletOutcome.statusCode)
                is CallOutcome.Responded -> {
                    val response = walletOutcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body() ?: return@withLock RemoteWalletDetailResult.InvalidResponse
                            val mapped = body.toRemoteFinanceWallet()
                            require(mapped.walletId == walletId) { "Mismatched walletId" }
                            mapped
                        }
                        400 -> {
                            response.errorBody()?.close()
                            return@withLock RemoteWalletDetailResult.ValidationError()
                        }
                        401 -> {
                            response.errorBody()?.close()
                            return@withLock RemoteWalletDetailResult.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            return@withLock RemoteWalletDetailResult.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            return@withLock RemoteWalletDetailResult.NotFound
                        }
                        409 -> {
                            response.errorBody()?.close()
                            return@withLock RemoteWalletDetailResult.Conflict
                        }
                        else -> {
                            response.errorBody()?.close()
                            return@withLock RemoteWalletDetailResult.ServerError(response.code())
                        }
                    }
                }
            }

            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteFinanceWalletState.Idle)
                return@withLock RemoteWalletDetailResult.SessionChanged
            }

            val balanceOutcome = executeWithSingleRefresh(owner) { auth ->
                api.getWalletBalance(authorization = auth, walletId = walletId)
            }
            val detailResult = when (balanceOutcome) {
                CallOutcome.AuthenticationRequired -> RemoteWalletDetailResult.AuthenticationRequired
                CallOutcome.SessionChanged -> {
                    stored = Stored(null, RemoteFinanceWalletState.Idle)
                    return@withLock RemoteWalletDetailResult.SessionChanged
                }
                CallOutcome.NetworkError -> RemoteWalletDetailResult.BalancesUnavailable(
                    wallet = wallet,
                    reason = RemoteBalanceUnavailableReason.NetworkError
                )
                is CallOutcome.ServerError -> RemoteWalletDetailResult.BalancesUnavailable(
                    wallet = wallet,
                    reason = RemoteBalanceUnavailableReason.ServerError(balanceOutcome.statusCode)
                )
                is CallOutcome.Responded -> {
                    val response = balanceOutcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body()
                            if (body == null) {
                                RemoteWalletDetailResult.InvalidResponse
                            } else {
                                val balance = body.toRemoteWalletBalance()
                                if (!metadataMatchesBalance(wallet, balance)) {
                                    RemoteWalletDetailResult.BalancesUnavailable(
                                        wallet = wallet,
                                        reason = RemoteBalanceUnavailableReason.InconsistentSnapshot
                                    )
                                } else {
                                    RemoteWalletDetailResult.Success(
                                        RemoteWalletWithBalance(metadata = wallet, balance = balance)
                                    )
                                }
                            }
                        }
                        400 -> {
                            response.errorBody()?.close()
                            RemoteWalletDetailResult.BalancesUnavailable(
                                wallet = wallet,
                                reason = RemoteBalanceUnavailableReason.ValidationError()
                            )
                        }
                        401 -> {
                            response.errorBody()?.close()
                            RemoteWalletDetailResult.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            RemoteWalletDetailResult.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            RemoteWalletDetailResult.BalancesUnavailable(
                                wallet = wallet,
                                reason = RemoteBalanceUnavailableReason.NotFound
                            )
                        }
                        409 -> {
                            response.errorBody()?.close()
                            RemoteWalletDetailResult.BalancesUnavailable(
                                wallet = wallet,
                                reason = RemoteBalanceUnavailableReason.Conflict
                            )
                        }
                        else -> {
                            response.errorBody()?.close()
                            RemoteWalletDetailResult.BalancesUnavailable(
                                wallet = wallet,
                                reason = RemoteBalanceUnavailableReason.ServerError(response.code())
                            )
                        }
                    }
                }
            }
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteFinanceWalletState.Idle)
                return@withLock RemoteWalletDetailResult.SessionChanged
            }
            detailResult
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            RemoteWalletDetailResult.NetworkError
        } catch (_: Exception) {
            RemoteWalletDetailResult.InvalidResponse
        }
    }

    /**
     * Explicit POST /api/v1/finance/wallets.
     * Pre-refreshes expired access token once before sending; never auto-retries after IOException, timeout, 401, or 5xx.
     * Accepts both 201 Created and 200 OK (idempotency replay via clientUuid).
     */
    suspend fun createWallet(
        input: RemoteWalletMutationInput,
        boundSession: AuthSessionSnapshot? = null
    ): RemoteWalletMutationResult<RemoteFinanceWallet> = mutex.withLock {
        val normalized = normalizeWalletMutationInput(input, includeClientUuid = true)
            ?: return@withLock RemoteWalletMutationResult.ValidationError(
                validateWalletMutationInputMessage(input, includeClientUuid = true)
            )

        executeWalletMutation(
            boundSession = boundSession,
            expectedWalletId = null,
            allowIdempotentOk = true
        ) { auth ->
            api.createWallet(
                authorization = auth,
                request = CreateWalletDto(
                    name = normalized.name,
                    kind = normalized.kind.name,
                    openingBalance = BigDecimal.valueOf(normalized.openingBalance),
                    iconKey = normalized.iconKey,
                    defaultWallet = normalized.defaultWallet,
                    clientUuid = normalized.clientUuid
                )
            )
        }
    }

    /**
     * Explicit PUT /api/v1/finance/wallets/{walletId}.
     * Pre-refreshes expired access token once before sending; never auto-retries after IOException, timeout, 401, or 5xx.
     */
    suspend fun updateWallet(
        walletId: Long,
        input: RemoteWalletMutationInput,
        boundSession: AuthSessionSnapshot? = null
    ): RemoteWalletMutationResult<RemoteFinanceWallet> = mutex.withLock {
        if (walletId <= 0L) {
            return@withLock RemoteWalletMutationResult.NotFound
        }
        val normalized = normalizeWalletMutationInput(input, includeClientUuid = false)
            ?: return@withLock RemoteWalletMutationResult.ValidationError(
                validateWalletMutationInputMessage(input, includeClientUuid = false)
            )

        executeWalletMutation(
            boundSession = boundSession,
            expectedWalletId = walletId,
            allowIdempotentOk = false
        ) { auth ->
            api.updateWallet(
                authorization = auth,
                walletId = walletId,
                request = UpdateWalletDto(
                    name = normalized.name,
                    kind = normalized.kind.name,
                    openingBalance = BigDecimal.valueOf(normalized.openingBalance),
                    iconKey = normalized.iconKey,
                    defaultWallet = normalized.defaultWallet
                )
            )
        }
    }

    /**
     * Explicit PATCH /api/v1/finance/wallets/{walletId}/archive.
     * Pre-refreshes expired access token once before sending; never auto-retries after IOException, timeout, 401, or 5xx.
     */
    suspend fun archiveWallet(
        walletId: Long,
        archived: Boolean,
        boundSession: AuthSessionSnapshot? = null
    ): RemoteWalletMutationResult<RemoteFinanceWallet> = mutex.withLock {
        if (walletId <= 0L) {
            return@withLock RemoteWalletMutationResult.NotFound
        }

        executeWalletMutation(
            boundSession = boundSession,
            expectedWalletId = walletId,
            allowIdempotentOk = false,
            verifyWallet = { wallet ->
                require(wallet.archived == archived && wallet.active == !archived) {
                    "Archive state mismatch"
                }
            }
        ) { auth ->
            api.archiveWallet(
                authorization = auth,
                walletId = walletId,
                request = ArchiveWalletDto(archived = archived)
            )
        }
    }

    /**
     * Explicit PATCH /api/v1/finance/wallets/{walletId}/default.
     * Pre-refreshes expired access token once before sending; never auto-retries after IOException, timeout, 401, or 5xx.
     */
    suspend fun setDefaultWallet(
        walletId: Long,
        boundSession: AuthSessionSnapshot? = null
    ): RemoteWalletMutationResult<RemoteFinanceWallet> = mutex.withLock {
        if (walletId <= 0L) {
            return@withLock RemoteWalletMutationResult.NotFound
        }

        executeWalletMutation(
            boundSession = boundSession,
            expectedWalletId = walletId,
            allowIdempotentOk = false,
            verifyWallet = { wallet ->
                require(wallet.defaultWallet && wallet.active && !wallet.archived) {
                    "Default wallet state mismatch"
                }
            }
        ) { auth ->
            api.setDefaultWallet(
                authorization = auth,
                walletId = walletId
            )
        }
    }

    private suspend fun executeWalletMutation(
        boundSession: AuthSessionSnapshot?,
        expectedWalletId: Long?,
        allowIdempotentOk: Boolean,
        verifyWallet: (RemoteFinanceWallet) -> Unit = {},
        call: suspend (authorization: String) -> Response<FinanceWalletDto>
    ): RemoteWalletMutationResult<RemoteFinanceWallet> {
        val current = sessionProvider() ?: return RemoteWalletMutationResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteFinanceWalletState.Idle)
            return RemoteWalletMutationResult.SessionChanged
        }
        val owner = boundSession ?: current

        val activeOwner = when (val resolved = resolveActiveSession(owner)) {
            is ActiveSessionResolution.Ready -> resolved.snapshot
            ActiveSessionResolution.AuthenticationRequired -> {
                return RemoteWalletMutationResult.AuthenticationRequired
            }
            ActiveSessionResolution.SessionChanged -> {
                stored = Stored(null, RemoteFinanceWalletState.Idle)
                return RemoteWalletMutationResult.SessionChanged
            }
            ActiveSessionResolution.NetworkError -> {
                return RemoteWalletMutationResult.NetworkError
            }
            is ActiveSessionResolution.ServerError -> {
                return RemoteWalletMutationResult.ServerError(resolved.statusCode)
            }
        }

        val response = try {
            call("Bearer " + activeOwner.accessToken)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: MalformedJsonException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteFinanceWalletState.Idle)
                return RemoteWalletMutationResult.SessionChanged
            }
            return RemoteWalletMutationResult.InvalidResponse
        } catch (_: JsonParseException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteFinanceWalletState.Idle)
                return RemoteWalletMutationResult.SessionChanged
            }
            return RemoteWalletMutationResult.InvalidResponse
        } catch (_: IOException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteFinanceWalletState.Idle)
                return RemoteWalletMutationResult.SessionChanged
            }
            return RemoteWalletMutationResult.NetworkError
        } catch (_: Exception) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteFinanceWalletState.Idle)
                return RemoteWalletMutationResult.SessionChanged
            }
            return RemoteWalletMutationResult.InvalidResponse
        }

        if (sessionProvider()?.sameLogin(owner) != true) {
            response.errorBody()?.close()
            stored = Stored(null, RemoteFinanceWalletState.Idle)
            return RemoteWalletMutationResult.SessionChanged
        }

        val code = response.code()
        val isSuccessStatus = if (allowIdempotentOk) {
            code == 201 || code == 200
        } else {
            code == 200
        }

        return when {
            isSuccessStatus -> {
                val body = response.body() ?: return RemoteWalletMutationResult.InvalidResponse
                val mapped = try {
                    body.toRemoteFinanceWallet().also { wallet ->
                        require(wallet.ownership == RemoteWalletOwnership.USER) {
                            "Mutated wallet must be user-owned"
                        }
                        if (expectedWalletId != null) {
                            require(wallet.walletId == expectedWalletId) { "walletId mismatch" }
                        }
                        verifyWallet(wallet)
                    }
                } catch (_: Exception) {
                    return RemoteWalletMutationResult.InvalidResponse
                }
                val idempotencyReplayed = if (allowIdempotentOk) {
                    code == 200 || response.headers()["Idempotency-Replayed"]?.equals("true", ignoreCase = true) == true
                } else {
                    false
                }
                invalidateRemoteBalances(owner.loginId)
                RemoteWalletMutationResult.Success(
                    data = mapped,
                    idempotencyReplayed = idempotencyReplayed
                )
            }
            code == 400 -> RemoteWalletMutationResult.ValidationError(parseSafeWalletErrorMessage(response.errorBody()))
            code == 401 -> {
                response.errorBody()?.close()
                RemoteWalletMutationResult.AuthenticationRequired
            }
            code == 403 -> RemoteWalletMutationResult.Forbidden(parseSafeWalletErrorMessage(response.errorBody()))
            code == 404 -> {
                response.errorBody()?.close()
                RemoteWalletMutationResult.NotFound
            }
            code == 409 -> RemoteWalletMutationResult.Conflict(parseSafeWalletErrorMessage(response.errorBody()))
            code == 429 -> RemoteWalletMutationResult.RateLimited(parseSafeWalletErrorMessage(response.errorBody()))
            else -> {
                val msg = parseSafeWalletErrorMessage(response.errorBody())
                RemoteWalletMutationResult.ServerError(statusCode = code, message = msg)
            }
        }
    }

    private fun normalizeWalletMutationInput(
        input: RemoteWalletMutationInput,
        includeClientUuid: Boolean
    ): RemoteWalletMutationInput? {
        val cleanName = input.name.trim()
        if (cleanName.isEmpty() || cleanName.length > MAX_REMOTE_WALLET_NAME_LENGTH) {
            return null
        }
        if (input.openingBalance < 0L || input.openingBalance > MAX_REMOTE_WALLET_OPENING_BALANCE_VND) {
            return null
        }
        val cleanIcon = input.iconKey?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanIcon != null && cleanIcon.length > MAX_REMOTE_WALLET_ICON_KEY_LENGTH) {
            return null
        }
        val cleanUuid = if (includeClientUuid) {
            input.clientUuid?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
                if (!canonicalUuidRegex.matches(raw)) return null
                raw.lowercase(Locale.ROOT)
            }
        } else {
            null
        }
        return RemoteWalletMutationInput(
            name = cleanName,
            kind = input.kind,
            openingBalance = input.openingBalance,
            iconKey = cleanIcon,
            defaultWallet = input.defaultWallet,
            clientUuid = cleanUuid
        )
    }

    private fun validateWalletMutationInputMessage(
        input: RemoteWalletMutationInput,
        includeClientUuid: Boolean
    ): String {
        val cleanName = input.name.trim()
        if (cleanName.isEmpty() || cleanName.length > MAX_REMOTE_WALLET_NAME_LENGTH) {
            return "Tên ví phải từ 1 đến $MAX_REMOTE_WALLET_NAME_LENGTH ký tự."
        }
        if (input.openingBalance < 0L || input.openingBalance > MAX_REMOTE_WALLET_OPENING_BALANCE_VND) {
            return "Số dư ban đầu phải là số nguyên VND từ 0 đến 999.999.999.999.999."
        }
        val cleanIcon = input.iconKey?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanIcon != null && cleanIcon.length > MAX_REMOTE_WALLET_ICON_KEY_LENGTH) {
            return "Biểu tượng ví không được vượt quá $MAX_REMOTE_WALLET_ICON_KEY_LENGTH ký tự."
        }
        if (includeClientUuid) {
            val cleanUuid = input.clientUuid?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanUuid != null && !canonicalUuidRegex.matches(cleanUuid)) {
                return "Mã định danh yêu cầu (clientUuid) không hợp lệ."
            }
        }
        return "Thông tin ví không hợp lệ."
    }

    private fun commitOrSessionChanged(
        owner: AuthSessionSnapshot,
        result: RemoteFinanceWalletState
    ): RemoteFinanceWalletState {
        if (sessionProvider()?.sameLogin(owner) != true) {
            stored = Stored(null, RemoteFinanceWalletState.Idle)
            return RemoteFinanceWalletState.SessionChanged
        }
        stored = Stored(owner, result)
        return result
    }
}

private val canonicalUuidRegex = Regex(
    "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
)

private fun parseSafeWalletErrorMessage(errorBody: ResponseBody?): String? {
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
            val cleaned = msg?.takeIf { it.isNotEmpty() && it.length <= 250 } ?: return null
            val lower = cleaned.lowercase(Locale.ROOT)
            if (lower.contains("select ") ||
                lower.contains("insert ") ||
                lower.contains("update ") ||
                lower.contains("delete ") ||
                lower.contains("jdbc") ||
                lower.contains("sql") ||
                lower.contains("bearer ") ||
                lower.contains("exception")
            ) {
                return null
            }
            cleaned
        }
    } catch (_: Exception) {
        null
    }
}

private const val MAX_WALLET_OPENING_VND = 999_999_999_999_999L
private val LONG_MIN_DECIMAL = BigDecimal.valueOf(Long.MIN_VALUE)
private val LONG_MAX_DECIMAL = BigDecimal.valueOf(Long.MAX_VALUE)
private val MAX_OPENING_DECIMAL = BigDecimal.valueOf(MAX_WALLET_OPENING_VND)

private fun parseWalletKind(raw: String?): RemoteWalletKind = when (raw) {
    "CASH" -> RemoteWalletKind.CASH
    "BANK" -> RemoteWalletKind.BANK
    "EWALLET" -> RemoteWalletKind.EWALLET
    else -> throw IllegalArgumentException("Invalid wallet kind")
}

private fun parseCalculationStatus(raw: String?): RemoteBalanceCalculationStatus = when (raw) {
    "AVAILABLE" -> RemoteBalanceCalculationStatus.AVAILABLE
    "UNAVAILABLE_FRACTIONAL_AMOUNT" -> RemoteBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT
    "UNAVAILABLE_OVERFLOW" -> RemoteBalanceCalculationStatus.UNAVAILABLE_OVERFLOW
    else -> throw IllegalArgumentException("Invalid wallet balance calculationStatus")
}

private fun parseWholeVndLong(
    value: BigDecimal?,
    min: BigDecimal = LONG_MIN_DECIMAL,
    max: BigDecimal = LONG_MAX_DECIMAL
): Long {
    val nonNull = requireNotNull(value) { "Monetary amount is required" }
    require(nonNull.stripTrailingZeros().scale() <= 0) {
        "Monetary amount must be an exact whole integer VND without fractional part"
    }
    require(nonNull >= min && nonNull <= max) {
        "Monetary amount is outside supported VND integer range"
    }
    return nonNull.longValueExact()
}

private fun parseOptionalNonNegativeVndLong(value: BigDecimal?): Long? {
    if (value == null) return null
    return parseWholeVndLong(value, min = BigDecimal.ZERO, max = LONG_MAX_DECIMAL)
}

fun FinanceWalletDto.toRemoteFinanceWallet(): RemoteFinanceWallet {
    val id = requireNotNull(walletId).also { require(it > 0L) }
    val cleanName = requireNotNull(name).trim().also {
        require(it.isNotEmpty() && it.length <= 50)
    }
    val resolvedKind = parseWalletKind(kind)
    val opening = parseWholeVndLong(openingBalance, min = BigDecimal.ZERO, max = MAX_OPENING_DECIMAL)
    val cleanUuid = clientUuid?.trim()?.takeIf { it.isNotEmpty() }?.also {
        require(it.length <= 64)
    }
    val cleanIconKey = iconKey?.trim()?.takeIf { it.isNotEmpty() }?.also {
        require(it.length <= 80)
    }
    val isDefault = requireNotNull(defaultWallet)
    val isActive = requireNotNull(active)
    val isArchived = requireNotNull(archived)
    require(isActive == !isArchived) { "Active and archived state mismatch" }
    require(!(isArchived && isDefault)) { "Archived wallet cannot be default" }

    val parsedCreatedAt = createdAt?.trim()?.takeIf { it.isNotEmpty() }?.let { Instant.parse(it) }
    val parsedUpdatedAt = updatedAt?.trim()?.takeIf { it.isNotEmpty() }?.let { Instant.parse(it) }

    return RemoteFinanceWallet(
        walletId = id,
        ownership = RemoteWalletOwnership.USER,
        clientUuid = cleanUuid,
        name = cleanName,
        kind = resolvedKind,
        openingBalance = opening,
        iconKey = cleanIconKey,
        defaultWallet = isDefault,
        active = isActive,
        archived = isArchived,
        createdAt = parsedCreatedAt,
        updatedAt = parsedUpdatedAt
    )
}

fun FinanceWalletBalanceDto.toRemoteWalletBalance(): RemoteWalletBalance {
    val id = requireNotNull(walletId).also { require(it > 0L) }
    val cleanName = requireNotNull(name).trim().also {
        require(it.isNotEmpty() && it.length <= 50)
    }
    val resolvedKind = parseWalletKind(kind)
    val opening = parseWholeVndLong(openingBalance, min = BigDecimal.ZERO, max = MAX_OPENING_DECIMAL)
    val txCount = requireNotNull(assignedTransactionCount).also { require(it >= 0L) }
    val isDefault = requireNotNull(defaultWallet)
    val isActive = requireNotNull(active)
    val isArchived = requireNotNull(archived)
    require(isActive == !isArchived) { "Active and archived state mismatch" }
    require(!(isArchived && isDefault)) { "Archived wallet cannot be default" }

    val status = parseCalculationStatus(calculationStatus)
    val cleanMessage = calculationMessage?.trim()?.takeIf { it.isNotEmpty() }?.also {
        require(it.length <= 500)
    }

    return if (status == RemoteBalanceCalculationStatus.AVAILABLE) {
        val income = parseWholeVndLong(totalAssignedIncome, min = BigDecimal.ZERO, max = LONG_MAX_DECIMAL)
        val expense = parseWholeVndLong(totalAssignedExpense, min = BigDecimal.ZERO, max = LONG_MAX_DECIMAL)
        val incoming = parseWholeVndLong(totalIncomingTransfers, min = BigDecimal.ZERO, max = LONG_MAX_DECIMAL)
        val outgoing = parseWholeVndLong(totalOutgoingTransfers, min = BigDecimal.ZERO, max = LONG_MAX_DECIMAL)
        val current = parseWholeVndLong(currentBalance, min = LONG_MIN_DECIMAL, max = LONG_MAX_DECIMAL)

        RemoteWalletBalance(
            walletId = id,
            name = cleanName,
            kind = resolvedKind,
            openingBalance = opening,
            totalAssignedIncome = income,
            totalAssignedExpense = expense,
            totalIncomingTransfers = incoming,
            totalOutgoingTransfers = outgoing,
            currentBalance = current,
            assignedTransactionCount = txCount,
            defaultWallet = isDefault,
            active = isActive,
            archived = isArchived,
            calculationStatus = status,
            calculationMessage = cleanMessage
        )
    } else {
        // Unavailable states must never fabricate or carry a partial/stale currentBalance.
        require(
            totalAssignedIncome == null &&
                totalAssignedExpense == null &&
                totalIncomingTransfers == null &&
                totalOutgoingTransfers == null &&
                currentBalance == null
        ) { "Unavailable balance status must not carry numeric calculated amounts" }

        RemoteWalletBalance(
            walletId = id,
            name = cleanName,
            kind = resolvedKind,
            openingBalance = opening,
            totalAssignedIncome = null,
            totalAssignedExpense = null,
            totalIncomingTransfers = null,
            totalOutgoingTransfers = null,
            currentBalance = null,
            assignedTransactionCount = txCount,
            defaultWallet = isDefault,
            active = isActive,
            archived = isArchived,
            calculationStatus = status,
            calculationMessage = cleanMessage
        )
    }
}

fun FinanceWalletBalancesSummaryDto.toRemoteWalletBalancesSummary(): RemoteWalletBalancesSummary {
    val includeArchivedFlag = requireNotNull(includeArchived)
    val count = requireNotNull(walletCount).also { require(it >= 0) }
    val unavailableCount = requireNotNull(unavailableWalletCount).also { require(it in 0..count) }
    val rawWallets = requireNotNull(wallets)
    require(rawWallets.size == count) { "walletCount does not match wallets list size" }

    val mappedWallets = rawWallets.map { it.toRemoteWalletBalance() }
    require(mappedWallets.map { it.walletId }.distinct().size == mappedWallets.size) {
        "Duplicate walletId in wallet balances summary"
    }
    if (!includeArchivedFlag) {
        require(mappedWallets.none { it.archived }) {
            "Unexpected archived wallet balance when includeArchived=false"
        }
    }

    val actualUnavailable = mappedWallets.count { it.calculationStatus != RemoteBalanceCalculationStatus.AVAILABLE }
    require(actualUnavailable == unavailableCount) {
        "unavailableWalletCount mismatch"
    }

    val status = parseCalculationStatus(calculationStatus)
    val cleanMessage = calculationMessage?.trim()?.takeIf { it.isNotEmpty() }?.also {
        require(it.length <= 500)
    }

    if (unavailableCount > 0) {
        require(status != RemoteBalanceCalculationStatus.AVAILABLE) {
            "Summary status cannot be AVAILABLE when unavailableWalletCount > 0"
        }
    }

    val openingTotal = parseOptionalNonNegativeVndLong(totalOpeningBalance)

    return if (status == RemoteBalanceCalculationStatus.AVAILABLE) {
        require(openingTotal != null) { "totalOpeningBalance is required when summary is AVAILABLE" }
        val incomeTotal = parseWholeVndLong(totalAssignedIncome, min = BigDecimal.ZERO, max = LONG_MAX_DECIMAL)
        val expenseTotal = parseWholeVndLong(totalAssignedExpense, min = BigDecimal.ZERO, max = LONG_MAX_DECIMAL)
        val currentTotal = parseWholeVndLong(totalCurrentBalance, min = LONG_MIN_DECIMAL, max = LONG_MAX_DECIMAL)

        RemoteWalletBalancesSummary(
            includeArchived = includeArchivedFlag,
            walletCount = count,
            unavailableWalletCount = 0,
            totalOpeningBalance = openingTotal,
            totalAssignedIncome = incomeTotal,
            totalAssignedExpense = expenseTotal,
            totalCurrentBalance = currentTotal,
            calculationStatus = status,
            calculationMessage = cleanMessage,
            wallets = mappedWallets
        )
    } else {
        require(
            totalAssignedIncome == null &&
                totalAssignedExpense == null &&
                totalCurrentBalance == null
        ) { "Unavailable summary status must not expose numeric aggregate currentBalance" }

        RemoteWalletBalancesSummary(
            includeArchived = includeArchivedFlag,
            walletCount = count,
            unavailableWalletCount = unavailableCount,
            totalOpeningBalance = openingTotal,
            totalAssignedIncome = null,
            totalAssignedExpense = null,
            totalCurrentBalance = null,
            calculationStatus = status,
            calculationMessage = cleanMessage,
            wallets = mappedWallets
        )
    }
}

private fun metadataMatchesBalance(
    metadata: RemoteFinanceWallet,
    balance: RemoteWalletBalance
): Boolean = metadata.walletId == balance.walletId &&
    metadata.name == balance.name &&
    metadata.kind == balance.kind &&
    metadata.openingBalance == balance.openingBalance &&
    metadata.defaultWallet == balance.defaultWallet &&
    metadata.active == balance.active &&
    metadata.archived == balance.archived

private fun pairConsistentSnapshot(
    wallets: List<RemoteFinanceWallet>,
    summary: RemoteWalletBalancesSummary
): List<RemoteWalletWithBalance>? {
    if (wallets.size != summary.wallets.size) return null
    val balanceById = summary.wallets.associateBy { it.walletId }
    if (balanceById.size != wallets.size) return null

    val paired = ArrayList<RemoteWalletWithBalance>(wallets.size)
    for (wallet in wallets) {
        val balance = balanceById[wallet.walletId] ?: return null
        if (!metadataMatchesBalance(wallet, balance)) return null
        paired.add(RemoteWalletWithBalance(metadata = wallet, balance = balance))
    }
    return paired
}
