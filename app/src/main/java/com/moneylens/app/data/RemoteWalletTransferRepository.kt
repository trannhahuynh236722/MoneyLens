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
import com.moneylens.app.data.remote.finance.CreateWalletTransferDto
import com.moneylens.app.data.remote.finance.WalletTransferApi
import com.moneylens.app.data.remote.finance.WalletTransferDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.ResponseBody
import retrofit2.Response
import java.io.IOException
import java.math.BigDecimal
import java.time.Instant
import java.util.Locale
import java.util.UUID

const val MAX_WALLET_TRANSFER_VND = 999_999_999_999_999L
const val MAX_WALLET_TRANSFER_NOTE_LENGTH = 500

private val CANONICAL_LOWERCASE_UUID_V4_REGEX =
    Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")

private val CANONICAL_UUID_ANY_VERSION_REGEX =
    Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

fun newCanonicalTransferClientUuid(): String =
    UUID.randomUUID().toString().lowercase(Locale.ROOT)

fun isValidCanonicalLowercaseUuidV4(value: String?): Boolean =
    value != null && CANONICAL_LOWERCASE_UUID_V4_REGEX.matches(value)

fun normalizeTransferNote(raw: String?): String? =
    raw?.trim()?.takeIf { it.isNotEmpty() }

data class RemoteWalletTransfer(
    val transferId: Long,
    val fromWalletId: Long,
    val toWalletId: Long,
    val amount: Long,
    val clientUuid: String,
    val note: String?,
    val createdAt: Instant?
)

data class CreateWalletTransferInput(
    val fromWalletId: Long,
    val toWalletId: Long,
    val amount: Long,
    val clientUuid: String,
    val note: String? = null
)

data class CreateWalletTransferOutcome(
    val transfer: RemoteWalletTransfer,
    val idempotencyReplayed: Boolean
)

enum class TransferUncertaintyReason {
    NETWORK_IO_OR_TIMEOUT,
    GATEWAY_OR_SERVER_UNCERTAIN
}

sealed interface WalletTransferResult<out T> {
    data class Success<T>(val data: T) : WalletTransferResult<T>
    data object AuthenticationRequired : WalletTransferResult<Nothing>
    data object Forbidden : WalletTransferResult<Nothing>
    data object NotFound : WalletTransferResult<Nothing>
    data class ValidationError(val message: String? = null) : WalletTransferResult<Nothing>
    data class Conflict(val message: String? = null) : WalletTransferResult<Nothing>
    data class RateLimited(val message: String? = null) : WalletTransferResult<Nothing>
    data class ServerError(val statusCode: Int, val message: String? = null) : WalletTransferResult<Nothing>
    data object NetworkError : WalletTransferResult<Nothing>
    data class UncertainOutcome(
        val reason: TransferUncertaintyReason,
        val statusCode: Int? = null,
        val message: String
    ) : WalletTransferResult<Nothing>
    data object InvalidResponse : WalletTransferResult<Nothing>
    data object SessionChanged : WalletTransferResult<Nothing>
}

sealed interface WalletTransferReconciliationResult {
    data class Found(val transfer: RemoteWalletTransfer) : WalletTransferReconciliationResult
    data class NotFoundInHistory(
        val clientUuid: String,
        val inspectedCount: Int
    ) : WalletTransferReconciliationResult
    data class Failed(val failure: WalletTransferResult<Nothing>) : WalletTransferReconciliationResult
}

sealed interface RemoteWalletTransferHistoryState {
    data object Idle : RemoteWalletTransferHistoryState
    data object Loading : RemoteWalletTransferHistoryState
    data class Success(val transfers: List<RemoteWalletTransfer>) : RemoteWalletTransferHistoryState
    data object AuthenticationRequired : RemoteWalletTransferHistoryState
    data object Forbidden : RemoteWalletTransferHistoryState
    data object NotFound : RemoteWalletTransferHistoryState
    data class ValidationError(val message: String? = null) : RemoteWalletTransferHistoryState
    data class RateLimited(val message: String? = null) : RemoteWalletTransferHistoryState
    data class ServerError(val statusCode: Int) : RemoteWalletTransferHistoryState
    data object NetworkError : RemoteWalletTransferHistoryState
    data object InvalidResponse : RemoteWalletTransferHistoryState
    data object SessionChanged : RemoteWalletTransferHistoryState
}

/**
 * Authenticated repository for immutable remote Wallet Transfers (MVP-05E2A).
 * - Completely isolated from local FinanceStore and TransactionStore (never reads or mutates them).
 * - Exposes only GET history/detail and POST createTransfer; no update/delete/reversal methods.
 * - Pre-refreshes expired access tokens before sending POST.
 * - NEVER auto-retries POST on IOException, timeout, 401, 429, or 5xx.
 * - Invalidates remote wallet balances on every committed transfer (201/200 replay or reconciled found).
 * - Binds every request to the initiating AuthSessionSnapshot loginId and discards stale responses on logout/switch.
 */
class RemoteWalletTransferRepository private constructor(
    api: WalletTransferApi?,
    private val sessionProvider: () -> AuthSessionSnapshot?,
    private val sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
    private val nowMillisProvider: () -> Long,
    private val onBalancesInvalidated: ((Long?) -> Unit)?,
    @Suppress("UNUSED_PARAMETER") internalMarker: Boolean
) {
    @JvmOverloads
    constructor(
        api: WalletTransferApi? = null,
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
        api: WalletTransferApi?,
        sessionProvider: () -> AuthSessionSnapshot?,
        sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
        nowMillisProvider: () -> Long = { System.currentTimeMillis() },
        onBalancesInvalidated: ((Long?) -> Unit)? = null
    ) : this(api, sessionProvider, sessionRefresher, nowMillisProvider, onBalancesInvalidated, true)

    private val api by lazy { api ?: ApiClient.walletTransferApi }
    private val mutex = Mutex()

    private class Stored(val owner: AuthSessionSnapshot?, val result: RemoteWalletTransferHistoryState)
    private var stored by mutableStateOf(Stored(null, RemoteWalletTransferHistoryState.Idle))

    val state: RemoteWalletTransferHistoryState
        get() {
            val current = sessionProvider()
            val saved = stored
            return when {
                current == null -> RemoteWalletTransferHistoryState.AuthenticationRequired
                !current.sameLogin(saved.owner) -> RemoteWalletTransferHistoryState.Idle
                else -> saved.result
            }
        }

    fun clearInMemoryState() {
        stored = Stored(null, RemoteWalletTransferHistoryState.Idle)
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

        // 401 on GET: allow at most ONE refresh + ONE retry for the same login; never loop.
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

    suspend fun listTransfers(
        walletId: Long? = null,
        boundSession: AuthSessionSnapshot? = null
    ): WalletTransferResult<List<RemoteWalletTransfer>> = mutex.withLock {
        if (walletId != null && walletId <= 0L) {
            return@withLock WalletTransferResult.ValidationError("Mã ví lọc không hợp lệ.")
        }
        val current = sessionProvider() ?: return@withLock WalletTransferResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteWalletTransferHistoryState.Idle)
            return@withLock WalletTransferResult.SessionChanged
        }
        val owner = boundSession ?: current
        stored = Stored(owner, RemoteWalletTransferHistoryState.Loading)

        val result = listTransfersInternal(owner, walletId)
        commitStoredHistoryState(owner, result)
        result
    }

    private suspend fun listTransfersInternal(
        owner: AuthSessionSnapshot,
        walletId: Long?
    ): WalletTransferResult<List<RemoteWalletTransfer>> {
        return try {
            when (val outcome = executeGetWithSingleRefresh(owner) { auth ->
                api.getWalletTransfers(authorization = auth, walletId = walletId)
            }) {
                GetCallOutcome.AuthenticationRequired -> WalletTransferResult.AuthenticationRequired
                GetCallOutcome.SessionChanged -> WalletTransferResult.SessionChanged
                GetCallOutcome.NetworkError -> WalletTransferResult.NetworkError
                is GetCallOutcome.ServerError -> WalletTransferResult.ServerError(outcome.statusCode)
                is GetCallOutcome.Responded -> {
                    val response = outcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body() ?: return WalletTransferResult.InvalidResponse
                            val mapped = body.map { it.toRemoteWalletTransfer() }
                            require(mapped.map { it.transferId }.distinct().size == mapped.size) {
                                "Duplicate transferId in transfer history"
                            }
                            if (walletId != null) {
                                require(mapped.all { it.fromWalletId == walletId || it.toWalletId == walletId }) {
                                    "Transfer row does not belong to filtered walletId"
                                }
                            }
                            WalletTransferResult.Success(mapped)
                        }
                        400 -> WalletTransferResult.ValidationError(parseSafeErrorMessage(response.errorBody()))
                        401 -> {
                            response.errorBody()?.close()
                            WalletTransferResult.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            WalletTransferResult.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            WalletTransferResult.NotFound
                        }
                        429 -> WalletTransferResult.RateLimited(parseSafeErrorMessage(response.errorBody()))
                        else -> WalletTransferResult.ServerError(
                            statusCode = response.code(),
                            message = parseSafeErrorMessage(response.errorBody())
                        )
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            stored = Stored(null, RemoteWalletTransferHistoryState.Idle)
            throw cancelled
        } catch (_: IOException) {
            WalletTransferResult.NetworkError
        } catch (_: Exception) {
            WalletTransferResult.InvalidResponse
        }
    }

    suspend fun getTransfer(
        transferId: Long,
        boundSession: AuthSessionSnapshot? = null
    ): WalletTransferResult<RemoteWalletTransfer> = mutex.withLock {
        if (transferId <= 0L) {
            return@withLock WalletTransferResult.NotFound
        }
        val current = sessionProvider() ?: return@withLock WalletTransferResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteWalletTransferHistoryState.Idle)
            return@withLock WalletTransferResult.SessionChanged
        }
        val owner = boundSession ?: current

        try {
            when (val outcome = executeGetWithSingleRefresh(owner) { auth ->
                api.getWalletTransfer(authorization = auth, transferId = transferId)
            }) {
                GetCallOutcome.AuthenticationRequired -> WalletTransferResult.AuthenticationRequired
                GetCallOutcome.SessionChanged -> {
                    stored = Stored(null, RemoteWalletTransferHistoryState.Idle)
                    WalletTransferResult.SessionChanged
                }
                GetCallOutcome.NetworkError -> WalletTransferResult.NetworkError
                is GetCallOutcome.ServerError -> WalletTransferResult.ServerError(outcome.statusCode)
                is GetCallOutcome.Responded -> {
                    val response = outcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body() ?: return@withLock WalletTransferResult.InvalidResponse
                            val mapped = body.toRemoteWalletTransfer()
                            require(mapped.transferId == transferId) { "transferId mismatch" }
                            WalletTransferResult.Success(mapped)
                        }
                        400 -> WalletTransferResult.ValidationError(parseSafeErrorMessage(response.errorBody()))
                        401 -> {
                            response.errorBody()?.close()
                            WalletTransferResult.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            WalletTransferResult.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            WalletTransferResult.NotFound
                        }
                        429 -> WalletTransferResult.RateLimited(parseSafeErrorMessage(response.errorBody()))
                        else -> WalletTransferResult.ServerError(
                            statusCode = response.code(),
                            message = parseSafeErrorMessage(response.errorBody())
                        )
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            WalletTransferResult.NetworkError
        } catch (_: Exception) {
            WalletTransferResult.InvalidResponse
        }
    }

    /**
     * Submits a remote wallet transfer via POST /api/v1/finance/wallet-transfers.
     * - Pre-refreshes expired access token BEFORE sending POST.
     * - NEVER auto-retries POST after IOException, timeout, 401, 429, or 5xx.
     * - Verifies server response fields match the submitted request and invalidates remote balances on 201 / 200 replay.
     */
    suspend fun createTransfer(
        input: CreateWalletTransferInput,
        boundSession: AuthSessionSnapshot? = null
    ): WalletTransferResult<CreateWalletTransferOutcome> = mutex.withLock {
        if (input.fromWalletId <= 0L) {
            return@withLock WalletTransferResult.ValidationError("Ví nguồn không hợp lệ.")
        }
        if (input.toWalletId <= 0L) {
            return@withLock WalletTransferResult.ValidationError("Ví nhận không hợp lệ.")
        }
        if (input.fromWalletId == input.toWalletId) {
            return@withLock WalletTransferResult.ValidationError("Ví nguồn và ví nhận phải khác nhau.")
        }
        if (input.amount !in 1L..MAX_WALLET_TRANSFER_VND) {
            return@withLock WalletTransferResult.ValidationError("Số tiền chuyển phải từ 1đ đến 999.999.999.999.999đ.")
        }
        val normalizedUuid = input.clientUuid.trim()
        if (!isValidCanonicalLowercaseUuidV4(normalizedUuid)) {
            return@withLock WalletTransferResult.ValidationError("Mã định danh giao dịch (UUID) không hợp lệ.")
        }
        val normalizedNote = normalizeTransferNote(input.note)
        if (normalizedNote != null && normalizedNote.length > MAX_WALLET_TRANSFER_NOTE_LENGTH) {
            return@withLock WalletTransferResult.ValidationError("Ghi chú không được vượt quá 500 ký tự.")
        }

        val current = sessionProvider() ?: return@withLock WalletTransferResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteWalletTransferHistoryState.Idle)
            return@withLock WalletTransferResult.SessionChanged
        }
        val owner = boundSession ?: current

        val activeOwner = when (val resolved = resolveActiveSession(owner)) {
            is ActiveSessionResolution.Ready -> resolved.snapshot
            ActiveSessionResolution.AuthenticationRequired -> {
                return@withLock WalletTransferResult.AuthenticationRequired
            }
            ActiveSessionResolution.SessionChanged -> {
                stored = Stored(null, RemoteWalletTransferHistoryState.Idle)
                return@withLock WalletTransferResult.SessionChanged
            }
            ActiveSessionResolution.NetworkError -> {
                return@withLock WalletTransferResult.NetworkError
            }
            is ActiveSessionResolution.ServerError -> {
                return@withLock WalletTransferResult.ServerError(resolved.statusCode)
            }
        }

        val postResponse = try {
            api.createWalletTransfer(
                authorization = "Bearer " + activeOwner.accessToken,
                request = CreateWalletTransferDto(
                    fromWalletId = input.fromWalletId,
                    toWalletId = input.toWalletId,
                    amount = input.amount,
                    clientUuid = normalizedUuid,
                    note = normalizedNote
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteWalletTransferHistoryState.Idle)
                return@withLock WalletTransferResult.SessionChanged
            }
            return@withLock WalletTransferResult.UncertainOutcome(
                reason = TransferUncertaintyReason.NETWORK_IO_OR_TIMEOUT,
                message = "Mất kết nối hoặc hết thời gian chờ khi chuyển tiền. Không rõ máy chủ đã ghi nhận hay chưa — ứng dụng không tự động gửi lại."
            )
        } catch (_: Exception) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteWalletTransferHistoryState.Idle)
                return@withLock WalletTransferResult.SessionChanged
            }
            return@withLock WalletTransferResult.InvalidResponse
        }

        if (sessionProvider()?.sameLogin(owner) != true) {
            postResponse.errorBody()?.close()
            stored = Stored(null, RemoteWalletTransferHistoryState.Idle)
            return@withLock WalletTransferResult.SessionChanged
        }

        when (val code = postResponse.code()) {
            200, 201 -> {
                val rawReplayHeader = postResponse.headers()["Idempotency-Replayed"]?.trim()?.lowercase(Locale.ROOT)
                if (rawReplayHeader != null && rawReplayHeader != "true" && rawReplayHeader != "false") {
                    return@withLock WalletTransferResult.InvalidResponse
                }
                if (code == 201 && rawReplayHeader == "true") {
                    return@withLock WalletTransferResult.InvalidResponse
                }
                val replayed = when (rawReplayHeader) {
                    "true" -> true
                    "false" -> false
                    else -> code == 200
                }
                val body = postResponse.body() ?: return@withLock WalletTransferResult.InvalidResponse
                val transfer = try {
                    body.toRemoteWalletTransfer().also { mapped ->
                        require(mapped.fromWalletId == input.fromWalletId) { "fromWalletId mismatch" }
                        require(mapped.toWalletId == input.toWalletId) { "toWalletId mismatch" }
                        require(mapped.amount == input.amount) { "amount mismatch" }
                        require(mapped.clientUuid == normalizedUuid) { "clientUuid mismatch" }
                        require(mapped.note == normalizedNote) { "note mismatch" }
                    }
                } catch (_: Exception) {
                    return@withLock WalletTransferResult.InvalidResponse
                }

                invalidateBalances(owner.loginId)
                WalletTransferResult.Success(
                    CreateWalletTransferOutcome(
                        transfer = transfer,
                        idempotencyReplayed = replayed
                    )
                )
            }
            400 -> WalletTransferResult.ValidationError(parseSafeErrorMessage(postResponse.errorBody()))
            401 -> {
                // Never refresh-and-retry POST after 401.
                postResponse.errorBody()?.close()
                WalletTransferResult.AuthenticationRequired
            }
            403 -> {
                postResponse.errorBody()?.close()
                WalletTransferResult.Forbidden
            }
            404 -> {
                postResponse.errorBody()?.close()
                WalletTransferResult.NotFound
            }
            409 -> WalletTransferResult.Conflict(parseSafeErrorMessage(postResponse.errorBody()))
            429 -> WalletTransferResult.RateLimited(parseSafeErrorMessage(postResponse.errorBody()))
            502, 503, 504 -> {
                val safeMsg = parseSafeErrorMessage(postResponse.errorBody())
                WalletTransferResult.UncertainOutcome(
                    reason = TransferUncertaintyReason.GATEWAY_OR_SERVER_UNCERTAIN,
                    statusCode = code,
                    message = safeMsg
                        ?: "Máy chủ phản hồi không rõ ràng ($code). Hãy kiểm tra lại lịch sử chuyển ví trước khi thử lại."
                )
            }
            else -> WalletTransferResult.ServerError(
                statusCode = code,
                message = parseSafeErrorMessage(postResponse.errorBody())
            )
        }
    }

    /**
     * Explicitly reconciles an uncertain transfer outcome via safe GET /api/v1/finance/wallet-transfers.
     * Matches [clientUuid] within the authenticated owner's transfer list.
     * If found, invalidates remote wallet balances so callers reload authoritative server balances.
     */
    suspend fun reconcileTransferByClientUuid(
        clientUuid: String,
        boundSession: AuthSessionSnapshot? = null
    ): WalletTransferReconciliationResult = mutex.withLock {
        val normalizedUuid = clientUuid.trim().lowercase(Locale.ROOT)
        if (!CANONICAL_UUID_ANY_VERSION_REGEX.matches(normalizedUuid)) {
            return@withLock WalletTransferReconciliationResult.Failed(
                WalletTransferResult.ValidationError("Mã định danh giao dịch không hợp lệ.")
            )
        }
        val current = sessionProvider()
            ?: return@withLock WalletTransferReconciliationResult.Failed(WalletTransferResult.AuthenticationRequired)
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteWalletTransferHistoryState.Idle)
            return@withLock WalletTransferReconciliationResult.Failed(WalletTransferResult.SessionChanged)
        }
        val owner = boundSession ?: current

        when (val listResult = listTransfersInternal(owner, walletId = null)) {
            is WalletTransferResult.Success -> {
                commitStoredHistoryState(owner, listResult)
                val match = listResult.data.firstOrNull { it.clientUuid == normalizedUuid }
                if (match != null) {
                    invalidateBalances(owner.loginId)
                    WalletTransferReconciliationResult.Found(match)
                } else {
                    WalletTransferReconciliationResult.NotFoundInHistory(
                        clientUuid = normalizedUuid,
                        inspectedCount = listResult.data.size
                    )
                }
            }
            WalletTransferResult.SessionChanged -> {
                stored = Stored(null, RemoteWalletTransferHistoryState.Idle)
                WalletTransferReconciliationResult.Failed(WalletTransferResult.SessionChanged)
            }
            WalletTransferResult.AuthenticationRequired -> {
                commitStoredHistoryState(owner, listResult)
                WalletTransferReconciliationResult.Failed(WalletTransferResult.AuthenticationRequired)
            }
            WalletTransferResult.Forbidden -> {
                commitStoredHistoryState(owner, listResult)
                WalletTransferReconciliationResult.Failed(WalletTransferResult.Forbidden)
            }
            WalletTransferResult.NotFound -> {
                commitStoredHistoryState(owner, listResult)
                WalletTransferReconciliationResult.Failed(WalletTransferResult.NotFound)
            }
            is WalletTransferResult.ValidationError -> {
                commitStoredHistoryState(owner, listResult)
                WalletTransferReconciliationResult.Failed(listResult)
            }
            is WalletTransferResult.Conflict -> {
                WalletTransferReconciliationResult.Failed(listResult)
            }
            is WalletTransferResult.RateLimited -> {
                commitStoredHistoryState(owner, listResult)
                WalletTransferReconciliationResult.Failed(listResult)
            }
            is WalletTransferResult.ServerError -> {
                commitStoredHistoryState(owner, listResult)
                WalletTransferReconciliationResult.Failed(listResult)
            }
            WalletTransferResult.NetworkError -> {
                commitStoredHistoryState(owner, listResult)
                WalletTransferReconciliationResult.Failed(WalletTransferResult.NetworkError)
            }
            is WalletTransferResult.UncertainOutcome -> {
                WalletTransferReconciliationResult.Failed(listResult)
            }
            WalletTransferResult.InvalidResponse -> {
                commitStoredHistoryState(owner, listResult)
                WalletTransferReconciliationResult.Failed(WalletTransferResult.InvalidResponse)
            }
        }
    }

    private fun invalidateBalances(ownerLoginId: Long) {
        RemoteFinanceWalletRepository.invalidateRemoteBalances(ownerLoginId)
        onBalancesInvalidated?.invoke(ownerLoginId)
    }

    private fun commitStoredHistoryState(
        owner: AuthSessionSnapshot,
        result: WalletTransferResult<List<RemoteWalletTransfer>>
    ) {
        if (sessionProvider()?.sameLogin(owner) != true) {
            stored = Stored(null, RemoteWalletTransferHistoryState.Idle)
            return
        }
        val mapped = when (result) {
            is WalletTransferResult.Success -> RemoteWalletTransferHistoryState.Success(result.data)
            WalletTransferResult.AuthenticationRequired -> RemoteWalletTransferHistoryState.AuthenticationRequired
            WalletTransferResult.Forbidden -> RemoteWalletTransferHistoryState.Forbidden
            WalletTransferResult.NotFound -> RemoteWalletTransferHistoryState.NotFound
            is WalletTransferResult.ValidationError ->
                RemoteWalletTransferHistoryState.ValidationError(result.message)
            is WalletTransferResult.Conflict -> RemoteWalletTransferHistoryState.InvalidResponse
            is WalletTransferResult.RateLimited ->
                RemoteWalletTransferHistoryState.RateLimited(result.message)
            is WalletTransferResult.ServerError ->
                RemoteWalletTransferHistoryState.ServerError(result.statusCode)
            WalletTransferResult.NetworkError -> RemoteWalletTransferHistoryState.NetworkError
            is WalletTransferResult.UncertainOutcome -> RemoteWalletTransferHistoryState.NetworkError
            WalletTransferResult.InvalidResponse -> RemoteWalletTransferHistoryState.InvalidResponse
            WalletTransferResult.SessionChanged -> RemoteWalletTransferHistoryState.SessionChanged
        }
        stored = Stored(owner, mapped)
    }
}

private val MIN_TRANSFER_DECIMAL = BigDecimal.ONE
private val MAX_TRANSFER_DECIMAL = BigDecimal.valueOf(MAX_WALLET_TRANSFER_VND)

private fun parseTransferAmountVnd(raw: BigDecimal?): Long {
    val nonNull = requireNotNull(raw) { "amount is required" }
    require(nonNull.stripTrailingZeros().scale() <= 0) {
        "Transfer amount must be an exact whole integer VND amount"
    }
    require(nonNull >= MIN_TRANSFER_DECIMAL && nonNull <= MAX_TRANSFER_DECIMAL) {
        "Transfer amount is out of supported range"
    }
    return nonNull.longValueExact()
}

private fun parseOptionalInstantStrict(raw: String?): Instant? {
    if (raw == null) return null
    val trimmed = raw.trim()
    require(trimmed.isNotEmpty()) { "Timestamp must not be blank" }
    return Instant.parse(trimmed)
}

fun WalletTransferDto.toRemoteWalletTransfer(): RemoteWalletTransfer {
    val id = requireNotNull(transferId) { "transferId is required" }.also {
        require(it > 0L) { "transferId must be positive" }
    }
    val fromId = requireNotNull(fromWalletId) { "fromWalletId is required" }.also {
        require(it > 0L) { "fromWalletId must be positive" }
    }
    val toId = requireNotNull(toWalletId) { "toWalletId is required" }.also {
        require(it > 0L) { "toWalletId must be positive" }
    }
    require(fromId != toId) { "fromWalletId and toWalletId must differ" }

    val parsedAmount = parseTransferAmountVnd(amount)

    val rawUuid = requireNotNull(clientUuid) { "clientUuid is required" }.trim().lowercase(Locale.ROOT)
    require(CANONICAL_UUID_ANY_VERSION_REGEX.matches(rawUuid)) {
        "clientUuid must be a canonical UUID"
    }

    val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() }?.also {
        require(it.length <= MAX_WALLET_TRANSFER_NOTE_LENGTH) {
            "Transfer note exceeds 500 characters"
        }
    }

    val parsedCreatedAt = parseOptionalInstantStrict(createdAt)

    return RemoteWalletTransfer(
        transferId = id,
        fromWalletId = fromId,
        toWalletId = toId,
        amount = parsedAmount,
        clientUuid = rawUuid,
        note = cleanNote,
        createdAt = parsedCreatedAt
    )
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
