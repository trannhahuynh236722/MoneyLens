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
import com.moneylens.app.data.remote.finance.CategoryBudgetSummaryDto
import com.moneylens.app.data.remote.finance.CreateMonthlyBudgetDto
import com.moneylens.app.data.remote.finance.MonthlyBudgetApi
import com.moneylens.app.data.remote.finance.MonthlyBudgetDto
import com.moneylens.app.data.remote.finance.MonthlyBudgetSummaryDto
import com.moneylens.app.data.remote.finance.OverallBudgetSummaryDto
import com.moneylens.app.data.remote.finance.UpdateMonthlyBudgetDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.ResponseBody
import retrofit2.Response
import java.io.IOException
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

const val MAX_MONTHLY_BUDGET_VND = 999_999_999_999_999L
const val MAX_MONTHLY_BUDGET_NOTE_LENGTH = 500

private val CANONICAL_YEAR_MONTH_REGEX = Regex("^[1-9][0-9]{3}-(0[1-9]|1[0-2])$")
private val STRICT_LOCAL_DATE_FORMATTER =
    DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT)

fun parseStrictBudgetYearMonth(raw: String?): YearMonth? {
    val trimmed = raw?.trim() ?: return null
    if (!CANONICAL_YEAR_MONTH_REGEX.matches(trimmed)) return null
    return runCatching { YearMonth.parse(trimmed) }.getOrNull()
}

fun normalizeBudgetNote(raw: String?): String? =
    raw?.trim()?.takeIf { it.isNotEmpty() }

enum class RemoteBudgetScope {
    OVERALL,
    CATEGORY
}

enum class RemoteBudgetCalculationStatus {
    AVAILABLE,
    UNAVAILABLE_FRACTIONAL_AMOUNT,
    UNAVAILABLE_OVERFLOW
}

data class RemoteMonthlyBudget(
    val budgetId: Long,
    val month: String,
    val scope: RemoteBudgetScope,
    val categoryId: Long?,
    val categoryName: String?,
    val categoryType: RemoteCategoryType?,
    val categorySystem: Boolean?,
    val categoryActive: Boolean?,
    val categoryArchived: Boolean?,
    val limitAmount: Long,
    val note: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?
)

data class RemoteOverallBudgetSummary(
    val budgetId: Long,
    val month: String,
    val limitAmount: Long,
    val note: String?,
    val spentAmount: Long?,
    val remainingAmount: Long?,
    val overspentAmount: Long?,
    val usagePercent: Long?,
    val exactUsagePercent: BigDecimal?,
    val nearLimit: Boolean,
    val overspent: Boolean,
    val calculationStatus: RemoteBudgetCalculationStatus,
    val calculationMessage: String?
)

data class RemoteCategoryBudgetSummary(
    val budgetId: Long,
    val month: String,
    val categoryId: Long,
    val categoryName: String,
    val categoryType: RemoteCategoryType,
    val categorySystem: Boolean,
    val categoryActive: Boolean,
    val categoryArchived: Boolean,
    val limitAmount: Long,
    val note: String?,
    val spentAmount: Long?,
    val remainingAmount: Long?,
    val overspentAmount: Long?,
    val usagePercent: Long?,
    val exactUsagePercent: BigDecimal?,
    val nearLimit: Boolean,
    val overspent: Boolean,
    val expenseTransactionCount: Long,
    val calculationStatus: RemoteBudgetCalculationStatus,
    val calculationMessage: String?
)

data class RemoteMonthlyBudgetSummary(
    val month: String,
    val periodStart: LocalDate,
    val periodEndExclusive: LocalDate,
    val overallSpendingStatus: RemoteBudgetCalculationStatus,
    val overallSpendingMessage: String?,
    val totalExpense: Long?,
    val uncategorizedExpense: Long?,
    val expenseTransactionCount: Long,
    val overallBudget: RemoteOverallBudgetSummary?,
    val categoryBudgets: List<RemoteCategoryBudgetSummary>
)

data class CreateMonthlyBudgetInput(
    val month: String,
    val categoryId: Long?,
    val limitAmount: Long,
    val note: String? = null
)

data class UpdateMonthlyBudgetInput(
    val limitAmount: Long,
    val note: String? = null
)

enum class BudgetMutationAction {
    CREATE,
    UPDATE,
    DELETE
}

enum class BudgetUncertaintyReason {
    NETWORK_IO_OR_TIMEOUT,
    GATEWAY_OR_SERVER_UNCERTAIN
}

sealed interface MonthlyBudgetResult<out T> {
    data class Success<T>(val data: T) : MonthlyBudgetResult<T>
    data object AuthenticationRequired : MonthlyBudgetResult<Nothing>
    data object Forbidden : MonthlyBudgetResult<Nothing>
    data object NotFound : MonthlyBudgetResult<Nothing>
    data class ValidationError(val message: String? = null) : MonthlyBudgetResult<Nothing>
    data class Conflict(val message: String? = null) : MonthlyBudgetResult<Nothing>
    data class RateLimited(val message: String? = null) : MonthlyBudgetResult<Nothing>
    data class ServerError(val statusCode: Int, val message: String? = null) : MonthlyBudgetResult<Nothing>
    data object NetworkError : MonthlyBudgetResult<Nothing>
    data class UncertainOutcome(
        val action: BudgetMutationAction,
        val reason: BudgetUncertaintyReason,
        val statusCode: Int? = null,
        val message: String
    ) : MonthlyBudgetResult<Nothing>
    data object InvalidResponse : MonthlyBudgetResult<Nothing>
    data object SessionChanged : MonthlyBudgetResult<Nothing>
}

sealed interface MonthlyBudgetCreateReconciliationResult {
    data class Found(val budget: RemoteMonthlyBudget) : MonthlyBudgetCreateReconciliationResult
    data class NotFoundInMonth(
        val month: String,
        val categoryId: Long?,
        val inspectedCount: Int
    ) : MonthlyBudgetCreateReconciliationResult
    data class Failed(val failure: MonthlyBudgetResult<Nothing>) : MonthlyBudgetCreateReconciliationResult
}

sealed interface RemoteMonthlyBudgetMonthState {
    data object Idle : RemoteMonthlyBudgetMonthState
    data object Loading : RemoteMonthlyBudgetMonthState
    data class Success(
        val month: String,
        val budgets: List<RemoteMonthlyBudget>,
        val summary: RemoteMonthlyBudgetSummary
    ) : RemoteMonthlyBudgetMonthState
    data class SummaryUnavailable(
        val month: String,
        val budgets: List<RemoteMonthlyBudget>,
        val reason: MonthlyBudgetResult<Nothing>
    ) : RemoteMonthlyBudgetMonthState
    data object AuthenticationRequired : RemoteMonthlyBudgetMonthState
    data object Forbidden : RemoteMonthlyBudgetMonthState
    data object NotFound : RemoteMonthlyBudgetMonthState
    data class ValidationError(val message: String? = null) : RemoteMonthlyBudgetMonthState
    data class RateLimited(val message: String? = null) : RemoteMonthlyBudgetMonthState
    data class ServerError(val statusCode: Int) : RemoteMonthlyBudgetMonthState
    data object NetworkError : RemoteMonthlyBudgetMonthState
    data object InvalidResponse : RemoteMonthlyBudgetMonthState
    data object SessionChanged : RemoteMonthlyBudgetMonthState
}

/**
 * Authenticated repository for remote Monthly Budgets (MVP-05E2B).
 * - Completely isolated from local FinanceStore and TransactionStore (never reads or mutates them).
 * - Never merges local and remote budgets or derives spending from Android transactions.
 * - Pre-refreshes expired access tokens before requests.
 * - NEVER auto-retries POST, PUT, or DELETE on IOException, timeout, 401, 429, or 5xx.
 * - Binds every call to the initiating AuthSessionSnapshot loginId and discards stale responses.
 */
class RemoteMonthlyBudgetRepository private constructor(
    api: MonthlyBudgetApi?,
    private val sessionProvider: () -> AuthSessionSnapshot?,
    private val sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
    private val nowMillisProvider: () -> Long,
    @Suppress("UNUSED_PARAMETER") internalMarker: Boolean
) {
    @JvmOverloads
    constructor(
        api: MonthlyBudgetApi? = null,
        sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() }
    ) : this(
        api = api,
        sessionProvider = sessionProvider,
        sessionRefresher = if (api == null) ({ snapshot -> DefaultSessionRefreshCoordinator.refresh(snapshot) }) else null,
        nowMillisProvider = { System.currentTimeMillis() },
        internalMarker = true
    )

    internal constructor(
        api: MonthlyBudgetApi?,
        sessionProvider: () -> AuthSessionSnapshot?,
        sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
        nowMillisProvider: () -> Long = { System.currentTimeMillis() }
    ) : this(api, sessionProvider, sessionRefresher, nowMillisProvider, true)

    private val api by lazy { api ?: ApiClient.monthlyBudgetApi }
    private val mutex = Mutex()

    private class Stored(val owner: AuthSessionSnapshot?, val result: RemoteMonthlyBudgetMonthState)
    private var stored by mutableStateOf(Stored(null, RemoteMonthlyBudgetMonthState.Idle))

    val state: RemoteMonthlyBudgetMonthState
        get() {
            val current = sessionProvider()
            val saved = stored
            return when {
                current == null -> RemoteMonthlyBudgetMonthState.AuthenticationRequired
                !current.sameLogin(saved.owner) -> RemoteMonthlyBudgetMonthState.Idle
                else -> saved.result
            }
        }

    fun clearInMemoryState() {
        stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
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

        // 401 on GET: allow at most ONE refresh + ONE GET retry for the same login; never loop.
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

    suspend fun listBudgets(
        month: String? = null,
        boundSession: AuthSessionSnapshot? = null
    ): MonthlyBudgetResult<List<RemoteMonthlyBudget>> = mutex.withLock {
        val normalizedMonth = if (month == null) {
            null
        } else {
            parseStrictBudgetYearMonth(month)?.toString()
                ?: return@withLock MonthlyBudgetResult.ValidationError("Tháng ngân sách phải theo định dạng YYYY-MM.")
        }

        val current = sessionProvider() ?: return@withLock MonthlyBudgetResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return@withLock MonthlyBudgetResult.SessionChanged
        }
        val owner = boundSession ?: current

        listBudgetsInternal(owner, normalizedMonth)
    }

    private suspend fun listBudgetsInternal(
        owner: AuthSessionSnapshot,
        normalizedMonth: String?
    ): MonthlyBudgetResult<List<RemoteMonthlyBudget>> {
        return try {
            when (val outcome = executeGetWithSingleRefresh(owner) { auth ->
                api.getBudgets(authorization = auth, month = normalizedMonth)
            }) {
                GetCallOutcome.AuthenticationRequired -> MonthlyBudgetResult.AuthenticationRequired
                GetCallOutcome.SessionChanged -> MonthlyBudgetResult.SessionChanged
                GetCallOutcome.NetworkError -> MonthlyBudgetResult.NetworkError
                is GetCallOutcome.ServerError -> MonthlyBudgetResult.ServerError(outcome.statusCode)
                is GetCallOutcome.Responded -> {
                    val response = outcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body() ?: return MonthlyBudgetResult.InvalidResponse
                            val mapped = body.map { it.toRemoteMonthlyBudget() }
                            require(mapped.map { it.budgetId }.distinct().size == mapped.size) {
                                "Duplicate budgetId in budget list"
                            }
                            if (normalizedMonth != null) {
                                require(mapped.all { it.month == normalizedMonth }) {
                                    "Budget month does not match requested filter"
                                }
                            }
                            require(
                                mapped.map { it.month to (it.categoryId ?: -1L) }.distinct().size == mapped.size
                            ) {
                                "Duplicate (month, scope) in budget list"
                            }
                            MonthlyBudgetResult.Success(mapped)
                        }
                        400 -> MonthlyBudgetResult.ValidationError(parseSafeErrorMessage(response.errorBody()))
                        401 -> {
                            response.errorBody()?.close()
                            MonthlyBudgetResult.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            MonthlyBudgetResult.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            MonthlyBudgetResult.NotFound
                        }
                        429 -> MonthlyBudgetResult.RateLimited(parseSafeErrorMessage(response.errorBody()))
                        else -> MonthlyBudgetResult.ServerError(
                            statusCode = response.code(),
                            message = parseSafeErrorMessage(response.errorBody())
                        )
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: MalformedJsonException) {
            MonthlyBudgetResult.InvalidResponse
        } catch (_: JsonParseException) {
            MonthlyBudgetResult.InvalidResponse
        } catch (_: IOException) {
            MonthlyBudgetResult.NetworkError
        } catch (_: Exception) {
            MonthlyBudgetResult.InvalidResponse
        }
    }

    suspend fun getBudget(
        budgetId: Long,
        boundSession: AuthSessionSnapshot? = null
    ): MonthlyBudgetResult<RemoteMonthlyBudget> = mutex.withLock {
        if (budgetId <= 0L) {
            return@withLock MonthlyBudgetResult.NotFound
        }
        val current = sessionProvider() ?: return@withLock MonthlyBudgetResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return@withLock MonthlyBudgetResult.SessionChanged
        }
        val owner = boundSession ?: current

        try {
            when (val outcome = executeGetWithSingleRefresh(owner) { auth ->
                api.getBudget(authorization = auth, budgetId = budgetId)
            }) {
                GetCallOutcome.AuthenticationRequired -> MonthlyBudgetResult.AuthenticationRequired
                GetCallOutcome.SessionChanged -> MonthlyBudgetResult.SessionChanged
                GetCallOutcome.NetworkError -> MonthlyBudgetResult.NetworkError
                is GetCallOutcome.ServerError -> MonthlyBudgetResult.ServerError(outcome.statusCode)
                is GetCallOutcome.Responded -> {
                    val response = outcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body() ?: return@withLock MonthlyBudgetResult.InvalidResponse
                            val mapped = body.toRemoteMonthlyBudget()
                            require(mapped.budgetId == budgetId) { "budgetId mismatch" }
                            MonthlyBudgetResult.Success(mapped)
                        }
                        400 -> MonthlyBudgetResult.ValidationError(parseSafeErrorMessage(response.errorBody()))
                        401 -> {
                            response.errorBody()?.close()
                            MonthlyBudgetResult.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            MonthlyBudgetResult.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            MonthlyBudgetResult.NotFound
                        }
                        429 -> MonthlyBudgetResult.RateLimited(parseSafeErrorMessage(response.errorBody()))
                        else -> MonthlyBudgetResult.ServerError(
                            statusCode = response.code(),
                            message = parseSafeErrorMessage(response.errorBody())
                        )
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: MalformedJsonException) {
            MonthlyBudgetResult.InvalidResponse
        } catch (_: JsonParseException) {
            MonthlyBudgetResult.InvalidResponse
        } catch (_: IOException) {
            MonthlyBudgetResult.NetworkError
        } catch (_: Exception) {
            MonthlyBudgetResult.InvalidResponse
        }
    }

    suspend fun getSummary(
        month: String,
        boundSession: AuthSessionSnapshot? = null
    ): MonthlyBudgetResult<RemoteMonthlyBudgetSummary> = mutex.withLock {
        val normalizedMonth = parseStrictBudgetYearMonth(month)?.toString()
            ?: return@withLock MonthlyBudgetResult.ValidationError("Tháng báo cáo phải theo định dạng YYYY-MM.")

        val current = sessionProvider() ?: return@withLock MonthlyBudgetResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return@withLock MonthlyBudgetResult.SessionChanged
        }
        val owner = boundSession ?: current

        getSummaryInternal(owner, normalizedMonth)
    }

    private suspend fun getSummaryInternal(
        owner: AuthSessionSnapshot,
        normalizedMonth: String
    ): MonthlyBudgetResult<RemoteMonthlyBudgetSummary> {
        return try {
            when (val outcome = executeGetWithSingleRefresh(owner) { auth ->
                api.getBudgetSummary(authorization = auth, month = normalizedMonth)
            }) {
                GetCallOutcome.AuthenticationRequired -> MonthlyBudgetResult.AuthenticationRequired
                GetCallOutcome.SessionChanged -> MonthlyBudgetResult.SessionChanged
                GetCallOutcome.NetworkError -> MonthlyBudgetResult.NetworkError
                is GetCallOutcome.ServerError -> MonthlyBudgetResult.ServerError(outcome.statusCode)
                is GetCallOutcome.Responded -> {
                    val response = outcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body() ?: return MonthlyBudgetResult.InvalidResponse
                            val mapped = body.toRemoteMonthlyBudgetSummary()
                            require(mapped.month == normalizedMonth) { "Summary month mismatch" }
                            MonthlyBudgetResult.Success(mapped)
                        }
                        400 -> MonthlyBudgetResult.ValidationError(parseSafeErrorMessage(response.errorBody()))
                        401 -> {
                            response.errorBody()?.close()
                            MonthlyBudgetResult.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            MonthlyBudgetResult.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            MonthlyBudgetResult.NotFound
                        }
                        429 -> MonthlyBudgetResult.RateLimited(parseSafeErrorMessage(response.errorBody()))
                        else -> MonthlyBudgetResult.ServerError(
                            statusCode = response.code(),
                            message = parseSafeErrorMessage(response.errorBody())
                        )
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: MalformedJsonException) {
            MonthlyBudgetResult.InvalidResponse
        } catch (_: JsonParseException) {
            MonthlyBudgetResult.InvalidResponse
        } catch (_: IOException) {
            MonthlyBudgetResult.NetworkError
        } catch (_: Exception) {
            MonthlyBudgetResult.InvalidResponse
        }
    }

    /**
     * Loads both the configured budgets (GET /budgets?month=) and the authoritative server summary
     * (GET /budgets/summary?month=) for [month], verifying cross-endpoint snapshot consistency.
     */
    suspend fun loadMonth(
        month: String,
        boundSession: AuthSessionSnapshot? = null
    ): RemoteMonthlyBudgetMonthState = mutex.withLock {
        val normalizedMonth = parseStrictBudgetYearMonth(month)?.toString()
            ?: return@withLock RemoteMonthlyBudgetMonthState.ValidationError(
                "Tháng ngân sách phải theo định dạng YYYY-MM."
            )

        val current = sessionProvider() ?: return@withLock RemoteMonthlyBudgetMonthState.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return@withLock RemoteMonthlyBudgetMonthState.SessionChanged
        }
        val owner = boundSession ?: current
        stored = Stored(owner, RemoteMonthlyBudgetMonthState.Loading)

        val listResult = try {
            listBudgetsInternal(owner, normalizedMonth)
        } catch (cancelled: CancellationException) {
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            throw cancelled
        }

        if (sessionProvider()?.sameLogin(owner) != true) {
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return@withLock RemoteMonthlyBudgetMonthState.SessionChanged
        }

        val budgets = when (listResult) {
            is MonthlyBudgetResult.Success -> listResult.data
            MonthlyBudgetResult.AuthenticationRequired -> {
                return@withLock commitOrSessionChanged(owner, RemoteMonthlyBudgetMonthState.AuthenticationRequired)
            }
            MonthlyBudgetResult.SessionChanged -> {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock RemoteMonthlyBudgetMonthState.SessionChanged
            }
            MonthlyBudgetResult.Forbidden -> {
                return@withLock commitOrSessionChanged(owner, RemoteMonthlyBudgetMonthState.Forbidden)
            }
            MonthlyBudgetResult.NotFound -> {
                return@withLock commitOrSessionChanged(owner, RemoteMonthlyBudgetMonthState.NotFound)
            }
            is MonthlyBudgetResult.ValidationError -> {
                return@withLock commitOrSessionChanged(
                    owner,
                    RemoteMonthlyBudgetMonthState.ValidationError(listResult.message)
                )
            }
            is MonthlyBudgetResult.RateLimited -> {
                return@withLock commitOrSessionChanged(
                    owner,
                    RemoteMonthlyBudgetMonthState.RateLimited(listResult.message)
                )
            }
            MonthlyBudgetResult.NetworkError -> {
                return@withLock commitOrSessionChanged(owner, RemoteMonthlyBudgetMonthState.NetworkError)
            }
            is MonthlyBudgetResult.ServerError -> {
                return@withLock commitOrSessionChanged(
                    owner,
                    RemoteMonthlyBudgetMonthState.ServerError(listResult.statusCode)
                )
            }
            MonthlyBudgetResult.InvalidResponse,
            is MonthlyBudgetResult.Conflict,
            is MonthlyBudgetResult.UncertainOutcome -> {
                return@withLock commitOrSessionChanged(owner, RemoteMonthlyBudgetMonthState.InvalidResponse)
            }
        }

        val summaryResult = try {
            getSummaryInternal(owner, normalizedMonth)
        } catch (cancelled: CancellationException) {
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            throw cancelled
        }

        if (sessionProvider()?.sameLogin(owner) != true) {
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return@withLock RemoteMonthlyBudgetMonthState.SessionChanged
        }

        val nextState = when (summaryResult) {
            is MonthlyBudgetResult.Success -> {
                if (!budgetsMatchSummary(budgets, summaryResult.data)) {
                    RemoteMonthlyBudgetMonthState.SummaryUnavailable(
                        month = normalizedMonth,
                        budgets = budgets,
                        reason = MonthlyBudgetResult.InvalidResponse
                    )
                } else {
                    RemoteMonthlyBudgetMonthState.Success(
                        month = normalizedMonth,
                        budgets = budgets,
                        summary = summaryResult.data
                    )
                }
            }
            MonthlyBudgetResult.AuthenticationRequired -> RemoteMonthlyBudgetMonthState.AuthenticationRequired
            MonthlyBudgetResult.SessionChanged -> {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock RemoteMonthlyBudgetMonthState.SessionChanged
            }
            MonthlyBudgetResult.Forbidden -> RemoteMonthlyBudgetMonthState.Forbidden
            is MonthlyBudgetResult.NotFound -> RemoteMonthlyBudgetMonthState.SummaryUnavailable(
                month = normalizedMonth,
                budgets = budgets,
                reason = summaryResult
            )
            is MonthlyBudgetResult.ValidationError -> RemoteMonthlyBudgetMonthState.SummaryUnavailable(
                month = normalizedMonth,
                budgets = budgets,
                reason = summaryResult
            )
            is MonthlyBudgetResult.RateLimited -> RemoteMonthlyBudgetMonthState.SummaryUnavailable(
                month = normalizedMonth,
                budgets = budgets,
                reason = summaryResult
            )
            is MonthlyBudgetResult.ServerError -> RemoteMonthlyBudgetMonthState.SummaryUnavailable(
                month = normalizedMonth,
                budgets = budgets,
                reason = summaryResult
            )
            is MonthlyBudgetResult.NetworkError -> RemoteMonthlyBudgetMonthState.SummaryUnavailable(
                month = normalizedMonth,
                budgets = budgets,
                reason = summaryResult
            )
            is MonthlyBudgetResult.InvalidResponse -> RemoteMonthlyBudgetMonthState.SummaryUnavailable(
                month = normalizedMonth,
                budgets = budgets,
                reason = summaryResult
            )
            is MonthlyBudgetResult.Conflict -> RemoteMonthlyBudgetMonthState.SummaryUnavailable(
                month = normalizedMonth,
                budgets = budgets,
                reason = summaryResult
            )
            is MonthlyBudgetResult.UncertainOutcome -> RemoteMonthlyBudgetMonthState.SummaryUnavailable(
                month = normalizedMonth,
                budgets = budgets,
                reason = summaryResult
            )
        }

        commitOrSessionChanged(owner, nextState)
    }

    /**
     * Explicit POST /api/v1/finance/budgets.
     * - Pre-refreshes expired access token BEFORE sending POST.
     * - NEVER auto-retries POST after IOException, timeout, 401, 429, or 5xx.
     * - Validates server response against submitted month, categoryId, limitAmount, and note.
     */
    suspend fun createBudget(
        input: CreateMonthlyBudgetInput,
        boundSession: AuthSessionSnapshot? = null
    ): MonthlyBudgetResult<RemoteMonthlyBudget> = mutex.withLock {
        val normalizedMonth = parseStrictBudgetYearMonth(input.month)?.toString()
            ?: return@withLock MonthlyBudgetResult.ValidationError("Tháng ngân sách phải theo định dạng YYYY-MM.")
        if (input.categoryId != null && input.categoryId <= 0L) {
            return@withLock MonthlyBudgetResult.ValidationError("Danh mục ngân sách không hợp lệ.")
        }
        if (input.limitAmount !in 1L..MAX_MONTHLY_BUDGET_VND) {
            return@withLock MonthlyBudgetResult.ValidationError(
                "Hạn mức ngân sách phải từ 1đ đến 999.999.999.999.999đ."
            )
        }
        val normalizedNote = normalizeBudgetNote(input.note)
        if (normalizedNote != null && normalizedNote.length > MAX_MONTHLY_BUDGET_NOTE_LENGTH) {
            return@withLock MonthlyBudgetResult.ValidationError("Ghi chú không được vượt quá 500 ký tự.")
        }

        val current = sessionProvider() ?: return@withLock MonthlyBudgetResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return@withLock MonthlyBudgetResult.SessionChanged
        }
        val owner = boundSession ?: current

        val activeOwner = when (val resolved = resolveActiveSession(owner)) {
            is ActiveSessionResolution.Ready -> resolved.snapshot
            ActiveSessionResolution.AuthenticationRequired -> {
                return@withLock MonthlyBudgetResult.AuthenticationRequired
            }
            ActiveSessionResolution.SessionChanged -> {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            ActiveSessionResolution.NetworkError -> {
                return@withLock MonthlyBudgetResult.NetworkError
            }
            is ActiveSessionResolution.ServerError -> {
                return@withLock MonthlyBudgetResult.ServerError(resolved.statusCode)
            }
        }

        val response = try {
            api.createBudget(
                authorization = "Bearer " + activeOwner.accessToken,
                request = CreateMonthlyBudgetDto(
                    month = normalizedMonth,
                    categoryId = input.categoryId,
                    limitAmount = input.limitAmount,
                    note = normalizedNote
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: MalformedJsonException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            return@withLock MonthlyBudgetResult.InvalidResponse
        } catch (_: JsonParseException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            return@withLock MonthlyBudgetResult.InvalidResponse
        } catch (_: IOException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            return@withLock MonthlyBudgetResult.UncertainOutcome(
                action = BudgetMutationAction.CREATE,
                reason = BudgetUncertaintyReason.NETWORK_IO_OR_TIMEOUT,
                message = "Mất kết nối hoặc hết thời gian chờ khi tạo ngân sách. Không rõ máy chủ đã lưu hay chưa — ứng dụng không tự động gửi lại."
            )
        } catch (_: Exception) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            return@withLock MonthlyBudgetResult.InvalidResponse
        }

        if (sessionProvider()?.sameLogin(owner) != true) {
            response.errorBody()?.close()
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return@withLock MonthlyBudgetResult.SessionChanged
        }

        when (val code = response.code()) {
            201 -> {
                val body = response.body() ?: return@withLock MonthlyBudgetResult.InvalidResponse
                val created = try {
                    body.toRemoteMonthlyBudget().also { mapped ->
                        val expectedScope = if (input.categoryId == null) {
                            RemoteBudgetScope.OVERALL
                        } else {
                            RemoteBudgetScope.CATEGORY
                        }
                        require(mapped.month == normalizedMonth) { "month mismatch" }
                        require(mapped.scope == expectedScope) { "scope mismatch" }
                        require(mapped.categoryId == input.categoryId) { "categoryId mismatch" }
                        require(mapped.limitAmount == input.limitAmount) { "limitAmount mismatch" }
                        require(mapped.note == normalizedNote) { "note mismatch" }
                    }
                } catch (_: Exception) {
                    return@withLock MonthlyBudgetResult.InvalidResponse
                }
                MonthlyBudgetResult.Success(created)
            }
            200 -> {
                response.errorBody()?.close()
                MonthlyBudgetResult.InvalidResponse
            }
            400 -> MonthlyBudgetResult.ValidationError(parseSafeErrorMessage(response.errorBody()))
            401 -> {
                response.errorBody()?.close()
                MonthlyBudgetResult.AuthenticationRequired
            }
            403 -> {
                response.errorBody()?.close()
                MonthlyBudgetResult.Forbidden
            }
            404 -> {
                response.errorBody()?.close()
                MonthlyBudgetResult.NotFound
            }
            409 -> MonthlyBudgetResult.Conflict(parseSafeErrorMessage(response.errorBody()))
            429 -> MonthlyBudgetResult.RateLimited(parseSafeErrorMessage(response.errorBody()))
            502, 503, 504 -> MonthlyBudgetResult.UncertainOutcome(
                action = BudgetMutationAction.CREATE,
                reason = BudgetUncertaintyReason.GATEWAY_OR_SERVER_UNCERTAIN,
                statusCode = code,
                message = parseSafeErrorMessage(response.errorBody())
                    ?: "Máy chủ phản hồi không rõ ràng ($code). Hãy kiểm tra danh sách ngân sách tháng trước khi gửi lại."
            )
            else -> MonthlyBudgetResult.ServerError(
                statusCode = code,
                message = parseSafeErrorMessage(response.errorBody())
            )
        }
    }

    /**
     * Explicit PUT /api/v1/finance/budgets/{budgetId}.
     * - Updates only limitAmount and note without changing month or category scope.
     * - NEVER auto-retries PUT after IOException, timeout, 401, 429, or 5xx.
     */
    suspend fun updateBudget(
        budgetId: Long,
        input: UpdateMonthlyBudgetInput,
        boundSession: AuthSessionSnapshot? = null
    ): MonthlyBudgetResult<RemoteMonthlyBudget> = mutex.withLock {
        if (budgetId <= 0L) {
            return@withLock MonthlyBudgetResult.NotFound
        }
        if (input.limitAmount !in 1L..MAX_MONTHLY_BUDGET_VND) {
            return@withLock MonthlyBudgetResult.ValidationError(
                "Hạn mức ngân sách phải từ 1đ đến 999.999.999.999.999đ."
            )
        }
        val normalizedNote = normalizeBudgetNote(input.note)
        if (normalizedNote != null && normalizedNote.length > MAX_MONTHLY_BUDGET_NOTE_LENGTH) {
            return@withLock MonthlyBudgetResult.ValidationError("Ghi chú không được vượt quá 500 ký tự.")
        }

        val current = sessionProvider() ?: return@withLock MonthlyBudgetResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return@withLock MonthlyBudgetResult.SessionChanged
        }
        val owner = boundSession ?: current

        val activeOwner = when (val resolved = resolveActiveSession(owner)) {
            is ActiveSessionResolution.Ready -> resolved.snapshot
            ActiveSessionResolution.AuthenticationRequired -> {
                return@withLock MonthlyBudgetResult.AuthenticationRequired
            }
            ActiveSessionResolution.SessionChanged -> {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            ActiveSessionResolution.NetworkError -> {
                return@withLock MonthlyBudgetResult.NetworkError
            }
            is ActiveSessionResolution.ServerError -> {
                return@withLock MonthlyBudgetResult.ServerError(resolved.statusCode)
            }
        }

        val response = try {
            api.updateBudget(
                authorization = "Bearer " + activeOwner.accessToken,
                budgetId = budgetId,
                request = UpdateMonthlyBudgetDto(
                    limitAmount = input.limitAmount,
                    note = normalizedNote
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: MalformedJsonException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            return@withLock MonthlyBudgetResult.InvalidResponse
        } catch (_: JsonParseException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            return@withLock MonthlyBudgetResult.InvalidResponse
        } catch (_: IOException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            return@withLock MonthlyBudgetResult.UncertainOutcome(
                action = BudgetMutationAction.UPDATE,
                reason = BudgetUncertaintyReason.NETWORK_IO_OR_TIMEOUT,
                message = "Mất kết nối hoặc hết thời gian chờ khi cập nhật ngân sách. Hãy tải lại dữ liệu máy chủ trước khi thử lại."
            )
        } catch (_: Exception) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            return@withLock MonthlyBudgetResult.InvalidResponse
        }

        if (sessionProvider()?.sameLogin(owner) != true) {
            response.errorBody()?.close()
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return@withLock MonthlyBudgetResult.SessionChanged
        }

        when (val code = response.code()) {
            200 -> {
                val body = response.body() ?: return@withLock MonthlyBudgetResult.InvalidResponse
                val updated = try {
                    body.toRemoteMonthlyBudget().also { mapped ->
                        require(mapped.budgetId == budgetId) { "budgetId mismatch" }
                        require(mapped.limitAmount == input.limitAmount) { "limitAmount mismatch" }
                        require(mapped.note == normalizedNote) { "note mismatch" }
                    }
                } catch (_: Exception) {
                    return@withLock MonthlyBudgetResult.InvalidResponse
                }
                MonthlyBudgetResult.Success(updated)
            }
            400 -> MonthlyBudgetResult.ValidationError(parseSafeErrorMessage(response.errorBody()))
            401 -> {
                response.errorBody()?.close()
                MonthlyBudgetResult.AuthenticationRequired
            }
            403 -> {
                response.errorBody()?.close()
                MonthlyBudgetResult.Forbidden
            }
            404 -> {
                response.errorBody()?.close()
                MonthlyBudgetResult.NotFound
            }
            409 -> MonthlyBudgetResult.Conflict(parseSafeErrorMessage(response.errorBody()))
            429 -> MonthlyBudgetResult.RateLimited(parseSafeErrorMessage(response.errorBody()))
            502, 503, 504 -> MonthlyBudgetResult.UncertainOutcome(
                action = BudgetMutationAction.UPDATE,
                reason = BudgetUncertaintyReason.GATEWAY_OR_SERVER_UNCERTAIN,
                statusCode = code,
                message = parseSafeErrorMessage(response.errorBody())
                    ?: "Máy chủ phản hồi không rõ ràng ($code). Hãy tải lại trạng thái ngân sách trước khi quyết định gửi lại."
            )
            else -> MonthlyBudgetResult.ServerError(
                statusCode = code,
                message = parseSafeErrorMessage(response.errorBody())
            )
        }
    }

    /**
     * Explicit DELETE /api/v1/finance/budgets/{budgetId}.
     * - NEVER auto-retries DELETE after IOException, timeout, 401, 429, or 5xx.
     */
    suspend fun deleteBudget(
        budgetId: Long,
        boundSession: AuthSessionSnapshot? = null
    ): MonthlyBudgetResult<Unit> = mutex.withLock {
        if (budgetId <= 0L) {
            return@withLock MonthlyBudgetResult.NotFound
        }
        val current = sessionProvider() ?: return@withLock MonthlyBudgetResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return@withLock MonthlyBudgetResult.SessionChanged
        }
        val owner = boundSession ?: current

        val activeOwner = when (val resolved = resolveActiveSession(owner)) {
            is ActiveSessionResolution.Ready -> resolved.snapshot
            ActiveSessionResolution.AuthenticationRequired -> {
                return@withLock MonthlyBudgetResult.AuthenticationRequired
            }
            ActiveSessionResolution.SessionChanged -> {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            ActiveSessionResolution.NetworkError -> {
                return@withLock MonthlyBudgetResult.NetworkError
            }
            is ActiveSessionResolution.ServerError -> {
                return@withLock MonthlyBudgetResult.ServerError(resolved.statusCode)
            }
        }

        val response = try {
            api.deleteBudget(
                authorization = "Bearer " + activeOwner.accessToken,
                budgetId = budgetId
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: MalformedJsonException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            return@withLock MonthlyBudgetResult.InvalidResponse
        } catch (_: JsonParseException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            return@withLock MonthlyBudgetResult.InvalidResponse
        } catch (_: IOException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            return@withLock MonthlyBudgetResult.UncertainOutcome(
                action = BudgetMutationAction.DELETE,
                reason = BudgetUncertaintyReason.NETWORK_IO_OR_TIMEOUT,
                message = "Mất kết nối hoặc hết thời gian chờ khi xóa ngân sách. Hãy tải lại danh sách từ máy chủ trước khi thử lại."
            )
        } catch (_: Exception) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                return@withLock MonthlyBudgetResult.SessionChanged
            }
            return@withLock MonthlyBudgetResult.InvalidResponse
        }

        if (sessionProvider()?.sameLogin(owner) != true) {
            response.errorBody()?.close()
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return@withLock MonthlyBudgetResult.SessionChanged
        }

        when (val code = response.code()) {
            204 -> MonthlyBudgetResult.Success(Unit)
            200 -> {
                response.errorBody()?.close()
                MonthlyBudgetResult.InvalidResponse
            }
            400 -> MonthlyBudgetResult.ValidationError(parseSafeErrorMessage(response.errorBody()))
            401 -> {
                response.errorBody()?.close()
                MonthlyBudgetResult.AuthenticationRequired
            }
            403 -> {
                response.errorBody()?.close()
                MonthlyBudgetResult.Forbidden
            }
            404 -> {
                response.errorBody()?.close()
                MonthlyBudgetResult.NotFound
            }
            409 -> MonthlyBudgetResult.Conflict(parseSafeErrorMessage(response.errorBody()))
            429 -> MonthlyBudgetResult.RateLimited(parseSafeErrorMessage(response.errorBody()))
            502, 503, 504 -> MonthlyBudgetResult.UncertainOutcome(
                action = BudgetMutationAction.DELETE,
                reason = BudgetUncertaintyReason.GATEWAY_OR_SERVER_UNCERTAIN,
                statusCode = code,
                message = parseSafeErrorMessage(response.errorBody())
                    ?: "Máy chủ phản hồi không rõ ràng ($code) khi xóa ngân sách. Hãy tải lại danh sách để kiểm tra."
            )
            else -> MonthlyBudgetResult.ServerError(
                statusCode = code,
                message = parseSafeErrorMessage(response.errorBody())
            )
        }
    }

    /**
     * Explicit read-only reconciliation after an uncertain POST /api/v1/finance/budgets.
     * Queries GET /api/v1/finance/budgets?month=[month] and inspects the matching scope
     * (OVERALL when [categoryId] == null, or CATEGORY matching [categoryId]).
     */
    suspend fun reconcileCreatedBudget(
        month: String,
        categoryId: Long?,
        boundSession: AuthSessionSnapshot? = null
    ): MonthlyBudgetCreateReconciliationResult = mutex.withLock {
        val normalizedMonth = parseStrictBudgetYearMonth(month)?.toString()
            ?: return@withLock MonthlyBudgetCreateReconciliationResult.Failed(
                MonthlyBudgetResult.ValidationError("Tháng ngân sách không hợp lệ.")
            )
        if (categoryId != null && categoryId <= 0L) {
            return@withLock MonthlyBudgetCreateReconciliationResult.Failed(
                MonthlyBudgetResult.ValidationError("Danh mục ngân sách không hợp lệ.")
            )
        }

        val current = sessionProvider()
            ?: return@withLock MonthlyBudgetCreateReconciliationResult.Failed(MonthlyBudgetResult.AuthenticationRequired)
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return@withLock MonthlyBudgetCreateReconciliationResult.Failed(MonthlyBudgetResult.SessionChanged)
        }
        val owner = boundSession ?: current

        when (val listResult = listBudgetsInternal(owner, normalizedMonth)) {
            is MonthlyBudgetResult.Success -> {
                val match = listResult.data.firstOrNull { budget ->
                    budget.month == normalizedMonth &&
                        if (categoryId == null) {
                            budget.scope == RemoteBudgetScope.OVERALL && budget.categoryId == null
                        } else {
                            budget.scope == RemoteBudgetScope.CATEGORY && budget.categoryId == categoryId
                        }
                }
                if (match != null) {
                    MonthlyBudgetCreateReconciliationResult.Found(match)
                } else {
                    MonthlyBudgetCreateReconciliationResult.NotFoundInMonth(
                        month = normalizedMonth,
                        categoryId = categoryId,
                        inspectedCount = listResult.data.size
                    )
                }
            }
            MonthlyBudgetResult.SessionChanged -> {
                stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
                MonthlyBudgetCreateReconciliationResult.Failed(MonthlyBudgetResult.SessionChanged)
            }
            MonthlyBudgetResult.AuthenticationRequired ->
                MonthlyBudgetCreateReconciliationResult.Failed(MonthlyBudgetResult.AuthenticationRequired)
            MonthlyBudgetResult.Forbidden ->
                MonthlyBudgetCreateReconciliationResult.Failed(MonthlyBudgetResult.Forbidden)
            MonthlyBudgetResult.NotFound ->
                MonthlyBudgetCreateReconciliationResult.Failed(MonthlyBudgetResult.NotFound)
            is MonthlyBudgetResult.ValidationError ->
                MonthlyBudgetCreateReconciliationResult.Failed(listResult)
            is MonthlyBudgetResult.Conflict ->
                MonthlyBudgetCreateReconciliationResult.Failed(listResult)
            is MonthlyBudgetResult.RateLimited ->
                MonthlyBudgetCreateReconciliationResult.Failed(listResult)
            is MonthlyBudgetResult.ServerError ->
                MonthlyBudgetCreateReconciliationResult.Failed(listResult)
            MonthlyBudgetResult.NetworkError ->
                MonthlyBudgetCreateReconciliationResult.Failed(MonthlyBudgetResult.NetworkError)
            is MonthlyBudgetResult.UncertainOutcome ->
                MonthlyBudgetCreateReconciliationResult.Failed(listResult)
            MonthlyBudgetResult.InvalidResponse ->
                MonthlyBudgetCreateReconciliationResult.Failed(MonthlyBudgetResult.InvalidResponse)
        }
    }

    private fun commitOrSessionChanged(
        owner: AuthSessionSnapshot,
        result: RemoteMonthlyBudgetMonthState
    ): RemoteMonthlyBudgetMonthState {
        if (sessionProvider()?.sameLogin(owner) != true) {
            stored = Stored(null, RemoteMonthlyBudgetMonthState.Idle)
            return RemoteMonthlyBudgetMonthState.SessionChanged
        }
        stored = Stored(owner, result)
        return result
    }
}

private val LONG_MIN_DECIMAL = BigDecimal.valueOf(Long.MIN_VALUE)
private val LONG_MAX_DECIMAL = BigDecimal.valueOf(Long.MAX_VALUE)
private val MAX_BUDGET_DECIMAL = BigDecimal.valueOf(MAX_MONTHLY_BUDGET_VND)
private val EIGHT_DECIMAL = BigDecimal.valueOf(8)

private fun parseWholeVndLong(
    raw: BigDecimal?,
    min: BigDecimal,
    max: BigDecimal
): Long {
    val nonNull = requireNotNull(raw) { "Monetary amount is required" }
    require(nonNull.stripTrailingZeros().scale() <= 0) {
        "Monetary amount must be an exact whole integer VND without fractional part"
    }
    require(nonNull >= min && nonNull <= max) {
        "Monetary amount is outside supported integer VND range"
    }
    return nonNull.longValueExact()
}

private fun parseBudgetLimitVnd(raw: BigDecimal?): Long =
    parseWholeVndLong(raw, min = BigDecimal.ONE, max = MAX_BUDGET_DECIMAL)

private fun parseExactUsagePercent(raw: BigDecimal?): BigDecimal {
    val nonNull = requireNotNull(raw) { "exactUsagePercent is required" }
    require(nonNull >= BigDecimal.ZERO) { "exactUsagePercent cannot be negative" }
    return nonNull
}

private fun parseBudgetCalculationStatus(raw: String?): RemoteBudgetCalculationStatus = when (raw) {
    "AVAILABLE" -> RemoteBudgetCalculationStatus.AVAILABLE
    "UNAVAILABLE_FRACTIONAL_AMOUNT" -> RemoteBudgetCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT
    "UNAVAILABLE_OVERFLOW" -> RemoteBudgetCalculationStatus.UNAVAILABLE_OVERFLOW
    else -> throw IllegalArgumentException("Invalid budget calculationStatus")
}

private fun parseOptionalInstantStrict(raw: String?): Instant? {
    if (raw == null) return null
    val trimmed = raw.trim()
    require(trimmed.isNotEmpty()) { "Timestamp must not be blank" }
    return Instant.parse(trimmed)
}

private fun parseStrictLocalDate(raw: String?): LocalDate {
    val trimmed = requireNotNull(raw) { "Date is required" }.trim()
    require(trimmed.isNotEmpty()) { "Date must not be blank" }
    return LocalDate.parse(trimmed, STRICT_LOCAL_DATE_FORMATTER)
}

private fun parseSanitizedCalculationMessage(raw: String?): String? =
    raw?.trim()?.takeIf { it.isNotEmpty() }?.also {
        require(it.length <= 500) { "calculationMessage too long" }
    }

fun MonthlyBudgetDto.toRemoteMonthlyBudget(): RemoteMonthlyBudget {
    val id = requireNotNull(budgetId) { "budgetId is required" }.also {
        require(it > 0L) { "budgetId must be positive" }
    }
    val ym = requireNotNull(parseStrictBudgetYearMonth(month)) { "Invalid budget month" }
    val normalizedMonth = ym.toString()

    val resolvedScope = when (scope) {
        "OVERALL" -> RemoteBudgetScope.OVERALL
        "CATEGORY" -> RemoteBudgetScope.CATEGORY
        else -> throw IllegalArgumentException("Invalid budget scope")
    }

    val resolvedCategoryType: RemoteCategoryType?
    if (resolvedScope == RemoteBudgetScope.OVERALL) {
        require(
            categoryId == null &&
                categoryName == null &&
                categoryType == null &&
                categorySystem == null &&
                categoryActive == null &&
                categoryArchived == null
        ) { "OVERALL budget must not carry category fields" }
        resolvedCategoryType = null
    } else {
        val catId = requireNotNull(categoryId) { "categoryId is required for CATEGORY budget" }
        require(catId > 0L) { "categoryId must be positive" }
        val catName = requireNotNull(categoryName).trim()
        require(catName.isNotEmpty() && catName.length <= 80) { "Invalid categoryName" }
        require(categoryType == "EXPENSE") { "Budget categoryType must be EXPENSE" }
        resolvedCategoryType = RemoteCategoryType.EXPENSE
        requireNotNull(categorySystem) { "categorySystem is required" }
        val isActive = requireNotNull(categoryActive) { "categoryActive is required" }
        val isArchived = requireNotNull(categoryArchived) { "categoryArchived is required" }
        require(isActive == !isArchived) { "categoryActive and categoryArchived mismatch" }
    }

    val parsedLimit = parseBudgetLimitVnd(limitAmount)
    val cleanNote = normalizeBudgetNote(note)?.also {
        require(it.length <= MAX_MONTHLY_BUDGET_NOTE_LENGTH) { "note exceeds 500 characters" }
    }

    return RemoteMonthlyBudget(
        budgetId = id,
        month = normalizedMonth,
        scope = resolvedScope,
        categoryId = categoryId,
        categoryName = categoryName?.trim()?.takeIf { it.isNotEmpty() },
        categoryType = resolvedCategoryType,
        categorySystem = categorySystem,
        categoryActive = categoryActive,
        categoryArchived = categoryArchived,
        limitAmount = parsedLimit,
        note = cleanNote,
        createdAt = parseOptionalInstantStrict(createdAt),
        updatedAt = parseOptionalInstantStrict(updatedAt)
    )
}

fun OverallBudgetSummaryDto.toRemoteOverallBudgetSummary(
    expectedMonth: String? = null
): RemoteOverallBudgetSummary {
    val id = requireNotNull(budgetId) { "overallBudget.budgetId is required" }.also {
        require(it > 0L) { "overallBudget.budgetId must be positive" }
    }
    val normalizedMonth = requireNotNull(parseStrictBudgetYearMonth(month)) { "Invalid overallBudget.month" }
        .toString()
    if (expectedMonth != null) {
        require(normalizedMonth == expectedMonth) { "overallBudget.month mismatch" }
    }
    val parsedLimit = parseBudgetLimitVnd(limitAmount)
    val cleanNote = normalizeBudgetNote(note)?.also {
        require(it.length <= MAX_MONTHLY_BUDGET_NOTE_LENGTH) { "note exceeds 500 characters" }
    }
    val status = parseBudgetCalculationStatus(calculationStatus)
    val isNear = requireNotNull(nearLimit) { "nearLimit is required" }
    val isOver = requireNotNull(overspent) { "overspent is required" }
    val cleanMsg = parseSanitizedCalculationMessage(calculationMessage)

    return if (status == RemoteBudgetCalculationStatus.AVAILABLE) {
        val spent = parseWholeVndLong(spentAmount, BigDecimal.ZERO, LONG_MAX_DECIMAL)
        val remaining = parseWholeVndLong(remainingAmount, LONG_MIN_DECIMAL, LONG_MAX_DECIMAL)
        val overspentAmt = parseWholeVndLong(overspentAmount, BigDecimal.ZERO, LONG_MAX_DECIMAL)
        val floorPercent = parseWholeVndLong(usagePercent, BigDecimal.ZERO, LONG_MAX_DECIMAL)
        val exactPercent = parseExactUsagePercent(exactUsagePercent)

        val limitBd = BigDecimal.valueOf(parsedLimit)
        val spentBd = BigDecimal.valueOf(spent)
        require(BigDecimal.valueOf(remaining) == limitBd.subtract(spentBd)) {
            "remainingAmount contradicts limitAmount - spentAmount"
        }
        require(isOver == (spent > parsedLimit)) { "overspent flag contradicts spentAmount vs limitAmount" }
        val expectedOverspent = if (isOver) spentBd.subtract(limitBd) else BigDecimal.ZERO
        require(BigDecimal.valueOf(overspentAmt) == expectedOverspent) {
            "overspentAmount contradicts spentAmount vs limitAmount"
        }
        val expectedNear = spentBd.multiply(BigDecimal.TEN) >= limitBd.multiply(EIGHT_DECIMAL)
        require(isNear == expectedNear) { "nearLimit flag contradicts 80% threshold" }

        RemoteOverallBudgetSummary(
            budgetId = id,
            month = normalizedMonth,
            limitAmount = parsedLimit,
            note = cleanNote,
            spentAmount = spent,
            remainingAmount = remaining,
            overspentAmount = overspentAmt,
            usagePercent = floorPercent,
            exactUsagePercent = exactPercent,
            nearLimit = isNear,
            overspent = isOver,
            calculationStatus = status,
            calculationMessage = cleanMsg
        )
    } else {
        require(
            spentAmount == null &&
                remainingAmount == null &&
                overspentAmount == null &&
                usagePercent == null &&
                exactUsagePercent == null
        ) { "Unavailable overall budget status must not carry numeric spending metrics" }
        require(!isNear && !isOver) { "Unavailable overall budget cannot mark nearLimit or overspent" }

        RemoteOverallBudgetSummary(
            budgetId = id,
            month = normalizedMonth,
            limitAmount = parsedLimit,
            note = cleanNote,
            spentAmount = null,
            remainingAmount = null,
            overspentAmount = null,
            usagePercent = null,
            exactUsagePercent = null,
            nearLimit = false,
            overspent = false,
            calculationStatus = status,
            calculationMessage = cleanMsg
        )
    }
}

fun CategoryBudgetSummaryDto.toRemoteCategoryBudgetSummary(
    expectedMonth: String? = null
): RemoteCategoryBudgetSummary {
    val id = requireNotNull(budgetId) { "categoryBudget.budgetId is required" }.also {
        require(it > 0L) { "categoryBudget.budgetId must be positive" }
    }
    val normalizedMonth = requireNotNull(parseStrictBudgetYearMonth(month)) { "Invalid categoryBudget.month" }
        .toString()
    if (expectedMonth != null) {
        require(normalizedMonth == expectedMonth) { "categoryBudget.month mismatch" }
    }
    val catId = requireNotNull(categoryId) { "categoryBudget.categoryId is required" }.also {
        require(it > 0L) { "categoryBudget.categoryId must be positive" }
    }
    val catName = requireNotNull(categoryName).trim().also {
        require(it.isNotEmpty() && it.length <= 80) { "Invalid categoryName" }
    }
    require(categoryType == "EXPENSE") { "categoryBudget.categoryType must be EXPENSE" }
    val isSystem = requireNotNull(categorySystem) { "categorySystem is required" }
    val isActive = requireNotNull(categoryActive) { "categoryActive is required" }
    val isArchived = requireNotNull(categoryArchived) { "categoryArchived is required" }
    require(isActive == !isArchived) { "categoryActive and categoryArchived mismatch" }

    val parsedLimit = parseBudgetLimitVnd(limitAmount)
    val cleanNote = normalizeBudgetNote(note)?.also {
        require(it.length <= MAX_MONTHLY_BUDGET_NOTE_LENGTH) { "note exceeds 500 characters" }
    }
    val txCount = requireNotNull(expenseTransactionCount) { "expenseTransactionCount is required" }
        .also { require(it >= 0L) { "expenseTransactionCount cannot be negative" } }
    val status = parseBudgetCalculationStatus(calculationStatus)
    val isNear = requireNotNull(nearLimit) { "nearLimit is required" }
    val isOver = requireNotNull(overspent) { "overspent is required" }
    val cleanMsg = parseSanitizedCalculationMessage(calculationMessage)

    return if (status == RemoteBudgetCalculationStatus.AVAILABLE) {
        val spent = parseWholeVndLong(spentAmount, BigDecimal.ZERO, LONG_MAX_DECIMAL)
        val remaining = parseWholeVndLong(remainingAmount, LONG_MIN_DECIMAL, LONG_MAX_DECIMAL)
        val overspentAmt = parseWholeVndLong(overspentAmount, BigDecimal.ZERO, LONG_MAX_DECIMAL)
        val floorPercent = parseWholeVndLong(usagePercent, BigDecimal.ZERO, LONG_MAX_DECIMAL)
        val exactPercent = parseExactUsagePercent(exactUsagePercent)

        val limitBd = BigDecimal.valueOf(parsedLimit)
        val spentBd = BigDecimal.valueOf(spent)
        require(BigDecimal.valueOf(remaining) == limitBd.subtract(spentBd)) {
            "remainingAmount contradicts limitAmount - spentAmount"
        }
        require(isOver == (spent > parsedLimit)) { "overspent flag contradicts spentAmount vs limitAmount" }
        val expectedOverspent = if (isOver) spentBd.subtract(limitBd) else BigDecimal.ZERO
        require(BigDecimal.valueOf(overspentAmt) == expectedOverspent) {
            "overspentAmount contradicts spentAmount vs limitAmount"
        }
        val expectedNear = spentBd.multiply(BigDecimal.TEN) >= limitBd.multiply(EIGHT_DECIMAL)
        require(isNear == expectedNear) { "nearLimit flag contradicts 80% threshold" }

        RemoteCategoryBudgetSummary(
            budgetId = id,
            month = normalizedMonth,
            categoryId = catId,
            categoryName = catName,
            categoryType = RemoteCategoryType.EXPENSE,
            categorySystem = isSystem,
            categoryActive = isActive,
            categoryArchived = isArchived,
            limitAmount = parsedLimit,
            note = cleanNote,
            spentAmount = spent,
            remainingAmount = remaining,
            overspentAmount = overspentAmt,
            usagePercent = floorPercent,
            exactUsagePercent = exactPercent,
            nearLimit = isNear,
            overspent = isOver,
            expenseTransactionCount = txCount,
            calculationStatus = status,
            calculationMessage = cleanMsg
        )
    } else {
        require(
            spentAmount == null &&
                remainingAmount == null &&
                overspentAmount == null &&
                usagePercent == null &&
                exactUsagePercent == null
        ) { "Unavailable category budget status must not carry numeric spending metrics" }
        require(!isNear && !isOver) { "Unavailable category budget cannot mark nearLimit or overspent" }

        RemoteCategoryBudgetSummary(
            budgetId = id,
            month = normalizedMonth,
            categoryId = catId,
            categoryName = catName,
            categoryType = RemoteCategoryType.EXPENSE,
            categorySystem = isSystem,
            categoryActive = isActive,
            categoryArchived = isArchived,
            limitAmount = parsedLimit,
            note = cleanNote,
            spentAmount = null,
            remainingAmount = null,
            overspentAmount = null,
            usagePercent = null,
            exactUsagePercent = null,
            nearLimit = false,
            overspent = false,
            expenseTransactionCount = txCount,
            calculationStatus = status,
            calculationMessage = cleanMsg
        )
    }
}

fun MonthlyBudgetSummaryDto.toRemoteMonthlyBudgetSummary(): RemoteMonthlyBudgetSummary {
    val ym = requireNotNull(parseStrictBudgetYearMonth(month)) { "Invalid summary month" }
    val normalizedMonth = ym.toString()
    val start = parseStrictLocalDate(periodStart)
    val endExcl = parseStrictLocalDate(periodEndExclusive)
    require(start == ym.atDay(1)) { "periodStart does not match first day of month" }
    require(endExcl == ym.plusMonths(1).atDay(1)) { "periodEndExclusive does not match first day of next month" }

    val status = parseBudgetCalculationStatus(overallSpendingStatus)
    val cleanMessage = parseSanitizedCalculationMessage(overallSpendingMessage)
    val txCount = requireNotNull(expenseTransactionCount) { "expenseTransactionCount is required" }
        .also { require(it >= 0L) { "expenseTransactionCount cannot be negative" } }

    val totalExp: Long?
    val uncatExp: Long?
    if (status == RemoteBudgetCalculationStatus.AVAILABLE) {
        totalExp = parseWholeVndLong(totalExpense, BigDecimal.ZERO, LONG_MAX_DECIMAL)
        uncatExp = uncategorizedExpense?.let { parseWholeVndLong(it, BigDecimal.ZERO, BigDecimal.valueOf(totalExp)) }
    } else {
        require(totalExpense == null) {
            "Unavailable overallSpendingStatus must not expose numeric totalExpense"
        }
        totalExp = null
        uncatExp = uncategorizedExpense?.let { parseWholeVndLong(it, BigDecimal.ZERO, LONG_MAX_DECIMAL) }
    }

    val mappedOverall = overallBudget?.toRemoteOverallBudgetSummary(normalizedMonth)
    if (mappedOverall != null && status != RemoteBudgetCalculationStatus.AVAILABLE) {
        require(mappedOverall.calculationStatus == status) {
            "overallBudget.calculationStatus contradicts overallSpendingStatus"
        }
    }

    val rawCategoryBudgets = requireNotNull(categoryBudgets) { "categoryBudgets list is required" }
    val mappedCategories = rawCategoryBudgets.map { it.toRemoteCategoryBudgetSummary(normalizedMonth) }
    require(mappedCategories.map { it.categoryId }.distinct().size == mappedCategories.size) {
        "Duplicate categoryId in categoryBudgets"
    }
    val allIds = buildList {
        mappedOverall?.let { add(it.budgetId) }
        mappedCategories.forEach { add(it.budgetId) }
    }
    require(allIds.distinct().size == allIds.size) {
        "Duplicate budgetId in summary"
    }

    return RemoteMonthlyBudgetSummary(
        month = normalizedMonth,
        periodStart = start,
        periodEndExclusive = endExcl,
        overallSpendingStatus = status,
        overallSpendingMessage = cleanMessage,
        totalExpense = totalExp,
        uncategorizedExpense = uncatExp,
        expenseTransactionCount = txCount,
        overallBudget = mappedOverall,
        categoryBudgets = mappedCategories
    )
}

private fun budgetsMatchSummary(
    budgets: List<RemoteMonthlyBudget>,
    summary: RemoteMonthlyBudgetSummary
): Boolean {
    val overallInList = budgets.filter { it.scope == RemoteBudgetScope.OVERALL }
    if (overallInList.size > 1) return false
    val overallBudget = overallInList.firstOrNull()
    val summaryOverall = summary.overallBudget
    if ((overallBudget == null) != (summaryOverall == null)) return false
    if (overallBudget != null && summaryOverall != null) {
        if (overallBudget.budgetId != summaryOverall.budgetId ||
            overallBudget.month != summaryOverall.month ||
            overallBudget.limitAmount != summaryOverall.limitAmount ||
            overallBudget.note != summaryOverall.note
        ) {
            return false
        }
    }

    val categoryInList = budgets.filter { it.scope == RemoteBudgetScope.CATEGORY }
    if (categoryInList.size != summary.categoryBudgets.size) return false
    val summaryCatById = summary.categoryBudgets.associateBy { it.budgetId }
    if (summaryCatById.size != categoryInList.size) return false
    for (budget in categoryInList) {
        val catSummary = summaryCatById[budget.budgetId] ?: return false
        if (budget.month != catSummary.month ||
            budget.categoryId != catSummary.categoryId ||
            budget.categoryName != catSummary.categoryName ||
            budget.limitAmount != catSummary.limitAmount ||
            budget.note != catSummary.note ||
            budget.categoryActive != catSummary.categoryActive ||
            budget.categoryArchived != catSummary.categoryArchived
        ) {
            return false
        }
    }
    return true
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
            val cleaned = msg?.takeIf { it.isNotEmpty() && it.length <= 250 } ?: return null
            val lower = cleaned.lowercase()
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
