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
import com.moneylens.app.data.remote.finance.ArchiveCategoryDto
import com.moneylens.app.data.remote.finance.CreateCategoryDto
import com.moneylens.app.data.remote.finance.FinanceCategoryApi
import com.moneylens.app.data.remote.finance.FinanceCategoryDto
import com.moneylens.app.data.remote.finance.UpdateCategoryDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.ResponseBody
import retrofit2.Response
import java.io.IOException
import java.util.Locale

const val MAX_REMOTE_CATEGORY_NAME_LENGTH = 80
const val MAX_REMOTE_CATEGORY_ICON_KEY_LENGTH = 80

val REMOTE_CATEGORY_PALETTE_HEX = listOf(
    "#FFE9CF",
    "#E3F1FF",
    "#FBE2EC",
    "#EEE6FF",
    "#E3F3ED",
    "#FFE9D5",
    "#E7E6F0"
)

enum class RemoteCategoryOwnership {
    SYSTEM,
    USER
}

enum class RemoteCategoryType {
    EXPENSE,
    INCOME
}

data class RemoteFinanceCategory(
    val categoryId: Long,
    val ownership: RemoteCategoryOwnership,
    val systemCategory: Boolean,
    val name: String,
    val type: RemoteCategoryType,
    val iconKey: String?,
    val colorHex: String?,
    val defaultCategory: Boolean,
    val active: Boolean,
    val archived: Boolean
)

data class RemoteCategoryMutationInput(
    val type: RemoteCategoryType,
    val name: String,
    val iconKey: String? = null,
    val colorHex: String? = null,
    val defaultCategory: Boolean = false
)

sealed interface RemoteFinanceCategoryState {
    data object Idle : RemoteFinanceCategoryState
    data object Loading : RemoteFinanceCategoryState
    data class Success(val categories: List<RemoteFinanceCategory>) : RemoteFinanceCategoryState
    data object AuthenticationRequired : RemoteFinanceCategoryState
    data object Forbidden : RemoteFinanceCategoryState
    data object NotFound : RemoteFinanceCategoryState
    data class ValidationError(val message: String? = null) : RemoteFinanceCategoryState
    data class ServerError(val statusCode: Int) : RemoteFinanceCategoryState
    data object NetworkError : RemoteFinanceCategoryState
    data object InvalidResponse : RemoteFinanceCategoryState
    data object SessionChanged : RemoteFinanceCategoryState
}

sealed interface RemoteCategoryMutationResult<out T> {
    data class Success<T>(val data: T) : RemoteCategoryMutationResult<T>
    data object AuthenticationRequired : RemoteCategoryMutationResult<Nothing>
    data object SessionChanged : RemoteCategoryMutationResult<Nothing>
    data class Forbidden(val message: String? = null) : RemoteCategoryMutationResult<Nothing>
    data object NotFound : RemoteCategoryMutationResult<Nothing>
    data class ValidationError(val message: String? = null) : RemoteCategoryMutationResult<Nothing>
    data class Conflict(val message: String? = null) : RemoteCategoryMutationResult<Nothing>
    data class RateLimited(val message: String? = null) : RemoteCategoryMutationResult<Nothing>
    data class ServerError(val statusCode: Int, val message: String? = null) : RemoteCategoryMutationResult<Nothing>
    data object NetworkError : RemoteCategoryMutationResult<Nothing>
    data object InvalidResponse : RemoteCategoryMutationResult<Nothing>
}

/**
 * Authenticated remote Finance Category repository (/api/v1/finance/categories).
 * Completely separate from FinanceStore and TransactionStore. Never mutates local state,
 * never infers IDs from local names, and discards stale responses on logout or account switch.
 */
class RemoteFinanceCategoryRepository private constructor(
    api: FinanceCategoryApi?,
    private val sessionProvider: () -> AuthSessionSnapshot?,
    private val sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
    private val nowMillisProvider: () -> Long,
    @Suppress("UNUSED_PARAMETER") internalMarker: Boolean
) {
    @JvmOverloads
    constructor(
        api: FinanceCategoryApi? = null,
        sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() }
    ) : this(
        api = api,
        sessionProvider = sessionProvider,
        sessionRefresher = if (api == null) ({ snapshot -> DefaultSessionRefreshCoordinator.refresh(snapshot) }) else null,
        nowMillisProvider = { System.currentTimeMillis() },
        internalMarker = true
    )

    internal constructor(
        api: FinanceCategoryApi?,
        sessionProvider: () -> AuthSessionSnapshot?,
        sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
        nowMillisProvider: () -> Long = { System.currentTimeMillis() }
    ) : this(api, sessionProvider, sessionRefresher, nowMillisProvider, true)

    companion object {
        private val _globalMutationEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 64)
        val globalMutationEvents: SharedFlow<Unit> = _globalMutationEvents.asSharedFlow()

        fun notifyMutation() {
            _globalMutationEvents.tryEmit(Unit)
        }
    }

    private val api by lazy { api ?: ApiClient.financeCategoryApi }
    private val mutex = Mutex()

    private class Stored(val owner: AuthSessionSnapshot?, val result: RemoteFinanceCategoryState)
    private var stored by mutableStateOf(Stored(null, RemoteFinanceCategoryState.Idle))

    val state: RemoteFinanceCategoryState
        get() {
            val current = sessionProvider()
            val saved = stored
            return when {
                current == null -> RemoteFinanceCategoryState.AuthenticationRequired
                !current.sameLogin(saved.owner) -> RemoteFinanceCategoryState.Idle
                else -> saved.result
            }
        }

    fun clearInMemoryState() {
        stored = Stored(null, RemoteFinanceCategoryState.Idle)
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

    private suspend fun <T> executeWithSingleRefresh(
        owner: AuthSessionSnapshot,
        call: suspend (authorization: String) -> Response<T>
    ): CallOutcome<T> {
        val activeOwner = when (val resolved = resolveActiveSession(owner)) {
            is ActiveSessionResolution.Ready -> resolved.snapshot
            ActiveSessionResolution.AuthenticationRequired -> return CallOutcome.AuthenticationRequired
            ActiveSessionResolution.SessionChanged -> return CallOutcome.SessionChanged
            ActiveSessionResolution.NetworkError -> return CallOutcome.NetworkError
            is ActiveSessionResolution.ServerError -> return CallOutcome.ServerError(resolved.statusCode)
        }

        val first = call("Bearer " + activeOwner.accessToken)
        if (sessionProvider()?.sameLogin(owner) != true) {
            first.errorBody()?.close()
            return CallOutcome.SessionChanged
        }

        if (first.code() != 401) {
            return CallOutcome.Responded(first)
        }

        // 401 on GET: allow at most ONE refresh + ONE retry for the same login; never loop.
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

    suspend fun load(
        type: RemoteCategoryType? = null,
        includeArchived: Boolean? = true
    ): RemoteFinanceCategoryState = mutex.withLock {
        val owner = sessionProvider() ?: return@withLock RemoteFinanceCategoryState.AuthenticationRequired
        stored = Stored(owner, RemoteFinanceCategoryState.Loading)

        val result = try {
            when (
                val outcome = executeWithSingleRefresh(owner) { auth ->
                    api.getCategories(
                        authorization = auth,
                        type = type?.name,
                        includeArchived = includeArchived
                    )
                }
            ) {
                CallOutcome.AuthenticationRequired -> RemoteFinanceCategoryState.AuthenticationRequired
                CallOutcome.SessionChanged -> {
                    stored = Stored(null, RemoteFinanceCategoryState.Idle)
                    return@withLock RemoteFinanceCategoryState.SessionChanged
                }
                CallOutcome.NetworkError -> RemoteFinanceCategoryState.NetworkError
                is CallOutcome.ServerError -> RemoteFinanceCategoryState.ServerError(outcome.statusCode)
                is CallOutcome.Responded -> {
                    val response = outcome.response
                    when (response.code()) {
                        200 -> {
                            val body = response.body()
                            if (body == null) {
                                RemoteFinanceCategoryState.InvalidResponse
                            } else {
                                RemoteFinanceCategoryState.Success(body.map { it.toRemoteFinanceCategory() })
                            }
                        }
                        400 -> {
                            response.errorBody()?.close()
                            RemoteFinanceCategoryState.ValidationError()
                        }
                        401 -> {
                            response.errorBody()?.close()
                            RemoteFinanceCategoryState.AuthenticationRequired
                        }
                        403 -> {
                            response.errorBody()?.close()
                            RemoteFinanceCategoryState.Forbidden
                        }
                        404 -> {
                            response.errorBody()?.close()
                            RemoteFinanceCategoryState.NotFound
                        }
                        else -> {
                            response.errorBody()?.close()
                            RemoteFinanceCategoryState.ServerError(response.code())
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            stored = Stored(null, RemoteFinanceCategoryState.Idle)
            throw cancelled
        } catch (_: IOException) {
            RemoteFinanceCategoryState.NetworkError
        } catch (_: Exception) {
            RemoteFinanceCategoryState.InvalidResponse
        }

        if (sessionProvider()?.sameLogin(owner) != true) {
            stored = Stored(null, RemoteFinanceCategoryState.Idle)
            return@withLock RemoteFinanceCategoryState.SessionChanged
        }

        stored = Stored(owner, result)
        result
    }

    /**
     * Explicit POST /api/v1/finance/categories.
     * Pre-refreshes expired access token once before sending; never auto-retries after IOException, timeout, 401, or 5xx.
     */
    suspend fun createCategory(
        input: RemoteCategoryMutationInput,
        boundSession: AuthSessionSnapshot? = null
    ): RemoteCategoryMutationResult<RemoteFinanceCategory> = mutex.withLock {
        val normalized = normalizeMutationInput(input)
            ?: return@withLock RemoteCategoryMutationResult.ValidationError(
                validateMutationInputMessage(input)
            )

        executeCategoryMutation(
            boundSession = boundSession,
            expectedCategoryId = null,
            expectedStatus = 201
        ) { auth ->
            api.createCategory(
                authorization = auth,
                request = CreateCategoryDto(
                    type = normalized.type.name,
                    name = normalized.name,
                    iconKey = normalized.iconKey,
                    colorHex = normalized.colorHex,
                    defaultCategory = normalized.defaultCategory
                )
            )
        }
    }

    /**
     * Explicit PUT /api/v1/finance/categories/{categoryId}.
     * Pre-refreshes expired access token once before sending; never auto-retries after IOException, timeout, 401, or 5xx.
     */
    suspend fun updateCategory(
        categoryId: Long,
        input: RemoteCategoryMutationInput,
        boundSession: AuthSessionSnapshot? = null
    ): RemoteCategoryMutationResult<RemoteFinanceCategory> = mutex.withLock {
        if (categoryId <= 0L) {
            return@withLock RemoteCategoryMutationResult.NotFound
        }
        val normalized = normalizeMutationInput(input)
            ?: return@withLock RemoteCategoryMutationResult.ValidationError(
                validateMutationInputMessage(input)
            )

        executeCategoryMutation(
            boundSession = boundSession,
            expectedCategoryId = categoryId,
            expectedStatus = 200
        ) { auth ->
            api.updateCategory(
                authorization = auth,
                categoryId = categoryId,
                request = UpdateCategoryDto(
                    type = normalized.type.name,
                    name = normalized.name,
                    iconKey = normalized.iconKey,
                    colorHex = normalized.colorHex,
                    defaultCategory = normalized.defaultCategory
                )
            )
        }
    }

    /**
     * Explicit PATCH /api/v1/finance/categories/{categoryId}/archive.
     * Pre-refreshes expired access token once before sending; never auto-retries after IOException, timeout, 401, or 5xx.
     */
    suspend fun archiveCategory(
        categoryId: Long,
        archived: Boolean,
        boundSession: AuthSessionSnapshot? = null
    ): RemoteCategoryMutationResult<RemoteFinanceCategory> = mutex.withLock {
        if (categoryId <= 0L) {
            return@withLock RemoteCategoryMutationResult.NotFound
        }

        executeCategoryMutation(
            boundSession = boundSession,
            expectedCategoryId = categoryId,
            expectedStatus = 200
        ) { auth ->
            api.archiveCategory(
                authorization = auth,
                categoryId = categoryId,
                request = ArchiveCategoryDto(archived = archived)
            )
        }
    }

    private suspend fun executeCategoryMutation(
        boundSession: AuthSessionSnapshot?,
        expectedCategoryId: Long?,
        expectedStatus: Int,
        call: suspend (authorization: String) -> Response<FinanceCategoryDto>
    ): RemoteCategoryMutationResult<RemoteFinanceCategory> {
        val current = sessionProvider() ?: return RemoteCategoryMutationResult.AuthenticationRequired
        if (boundSession != null && !current.sameLogin(boundSession)) {
            stored = Stored(null, RemoteFinanceCategoryState.Idle)
            return RemoteCategoryMutationResult.SessionChanged
        }
        val owner = boundSession ?: current

        val activeOwner = when (val resolved = resolveActiveSession(owner)) {
            is ActiveSessionResolution.Ready -> resolved.snapshot
            ActiveSessionResolution.AuthenticationRequired -> {
                return RemoteCategoryMutationResult.AuthenticationRequired
            }
            ActiveSessionResolution.SessionChanged -> {
                stored = Stored(null, RemoteFinanceCategoryState.Idle)
                return RemoteCategoryMutationResult.SessionChanged
            }
            ActiveSessionResolution.NetworkError -> {
                return RemoteCategoryMutationResult.NetworkError
            }
            is ActiveSessionResolution.ServerError -> {
                return RemoteCategoryMutationResult.ServerError(resolved.statusCode)
            }
        }

        val response = try {
            call("Bearer " + activeOwner.accessToken)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: MalformedJsonException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteFinanceCategoryState.Idle)
                return RemoteCategoryMutationResult.SessionChanged
            }
            return RemoteCategoryMutationResult.InvalidResponse
        } catch (_: JsonParseException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteFinanceCategoryState.Idle)
                return RemoteCategoryMutationResult.SessionChanged
            }
            return RemoteCategoryMutationResult.InvalidResponse
        } catch (_: IOException) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteFinanceCategoryState.Idle)
                return RemoteCategoryMutationResult.SessionChanged
            }
            return RemoteCategoryMutationResult.NetworkError
        } catch (_: Exception) {
            if (sessionProvider()?.sameLogin(owner) != true) {
                stored = Stored(null, RemoteFinanceCategoryState.Idle)
                return RemoteCategoryMutationResult.SessionChanged
            }
            return RemoteCategoryMutationResult.InvalidResponse
        }

        if (sessionProvider()?.sameLogin(owner) != true) {
            response.errorBody()?.close()
            stored = Stored(null, RemoteFinanceCategoryState.Idle)
            return RemoteCategoryMutationResult.SessionChanged
        }

        return when (val code = response.code()) {
            expectedStatus -> {
                val body = response.body() ?: return RemoteCategoryMutationResult.InvalidResponse
                val mapped = try {
                    body.toRemoteFinanceCategory().also { cat ->
                        require(!cat.systemCategory && cat.ownership == RemoteCategoryOwnership.USER) {
                            "Mutated category must be user-owned"
                        }
                        if (expectedCategoryId != null) {
                            require(cat.categoryId == expectedCategoryId) { "categoryId mismatch" }
                        }
                    }
                } catch (_: Exception) {
                    return RemoteCategoryMutationResult.InvalidResponse
                }
                notifyMutation()
                RemoteCategoryMutationResult.Success(mapped)
            }
            400 -> RemoteCategoryMutationResult.ValidationError(parseSafeCategoryErrorMessage(response.errorBody()))
            401 -> {
                response.errorBody()?.close()
                RemoteCategoryMutationResult.AuthenticationRequired
            }
            403 -> RemoteCategoryMutationResult.Forbidden(parseSafeCategoryErrorMessage(response.errorBody()))
            404 -> {
                response.errorBody()?.close()
                RemoteCategoryMutationResult.NotFound
            }
            409 -> RemoteCategoryMutationResult.Conflict(parseSafeCategoryErrorMessage(response.errorBody()))
            429 -> RemoteCategoryMutationResult.RateLimited(parseSafeCategoryErrorMessage(response.errorBody()))
            else -> {
                val msg = parseSafeCategoryErrorMessage(response.errorBody())
                RemoteCategoryMutationResult.ServerError(statusCode = code, message = msg)
            }
        }
    }

    private fun normalizeMutationInput(input: RemoteCategoryMutationInput): RemoteCategoryMutationInput? {
        val cleanName = input.name.trim()
        if (cleanName.isEmpty() || cleanName.length > MAX_REMOTE_CATEGORY_NAME_LENGTH) {
            return null
        }
        val cleanIcon = input.iconKey?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanIcon != null && cleanIcon.length > MAX_REMOTE_CATEGORY_ICON_KEY_LENGTH) {
            return null
        }
        val cleanColor = input.colorHex?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            if (!hexColorRegex.matches(raw)) return null
            raw.uppercase(Locale.ROOT)
        }
        if (input.defaultCategory && input.type != RemoteCategoryType.EXPENSE) {
            return null
        }
        return RemoteCategoryMutationInput(
            type = input.type,
            name = cleanName,
            iconKey = cleanIcon,
            colorHex = cleanColor,
            defaultCategory = input.defaultCategory
        )
    }

    private fun validateMutationInputMessage(input: RemoteCategoryMutationInput): String {
        val cleanName = input.name.trim()
        if (cleanName.isEmpty() || cleanName.length > MAX_REMOTE_CATEGORY_NAME_LENGTH) {
            return "Tên danh mục phải từ 1 đến $MAX_REMOTE_CATEGORY_NAME_LENGTH ký tự."
        }
        val cleanIcon = input.iconKey?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanIcon != null && cleanIcon.length > MAX_REMOTE_CATEGORY_ICON_KEY_LENGTH) {
            return "Biểu tượng không được vượt quá $MAX_REMOTE_CATEGORY_ICON_KEY_LENGTH ký tự."
        }
        val cleanColor = input.colorHex?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanColor != null && !hexColorRegex.matches(cleanColor)) {
            return "Mã màu danh mục phải theo định dạng #RRGGBB."
        }
        if (input.defaultCategory && input.type != RemoteCategoryType.EXPENSE) {
            return "Chỉ danh mục chi tiêu mới có thể đặt làm mặc định."
        }
        return "Thông tin danh mục không hợp lệ."
    }
}

private fun parseSafeCategoryErrorMessage(errorBody: ResponseBody?): String? {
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

private val hexColorRegex = Regex("^#[0-9A-Fa-f]{6}$")

fun FinanceCategoryDto.toRemoteFinanceCategory(): RemoteFinanceCategory {
    val id = requireNotNull(categoryId).also { require(it > 0L) }
    val resolvedOwnership = when (ownership) {
        "SYSTEM" -> RemoteCategoryOwnership.SYSTEM
        "USER" -> RemoteCategoryOwnership.USER
        else -> throw IllegalArgumentException("Invalid category ownership")
    }
    val isSystem = requireNotNull(systemCategory)
    require((resolvedOwnership == RemoteCategoryOwnership.SYSTEM) == isSystem) {
        "Ownership and systemCategory mismatch"
    }
    val cleanName = requireNotNull(name).trim().also {
        require(it.isNotEmpty() && it.length <= 80)
    }
    val resolvedType = when (type) {
        "EXPENSE" -> RemoteCategoryType.EXPENSE
        "INCOME" -> RemoteCategoryType.INCOME
        else -> throw IllegalArgumentException("Invalid category type")
    }
    val cleanIconKey = iconKey?.trim()?.takeIf { it.isNotEmpty() }?.also {
        require(it.length <= 80)
    }
    val cleanColorHex = colorHex?.trim()?.takeIf { it.isNotEmpty() }?.also {
        require(hexColorRegex.matches(it))
    }?.uppercase(Locale.ROOT)
    val isDefault = requireNotNull(defaultCategory)
    val isActive = requireNotNull(active)
    val isArchived = requireNotNull(archived)
    require(isActive == !isArchived) { "Active and archived state mismatch" }

    return RemoteFinanceCategory(
        categoryId = id,
        ownership = resolvedOwnership,
        systemCategory = isSystem,
        name = cleanName,
        type = resolvedType,
        iconKey = cleanIconKey,
        colorHex = cleanColorHex,
        defaultCategory = isDefault,
        active = isActive,
        archived = isArchived
    )
}
