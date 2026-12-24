package com.moneylens.app.data.auth

import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.auth.AuthApi
import com.moneylens.app.data.remote.auth.RefreshRequestDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

sealed interface SessionRefreshResult {
    data class Refreshed(val snapshot: AuthSessionSnapshot) : SessionRefreshResult
    data object SessionChanged : SessionRefreshResult
    data object AuthenticationRequired : SessionRefreshResult
    data object NetworkError : SessionRefreshResult
    data class ServerError(val statusCode: Int) : SessionRefreshResult
}

/**
 * Single-flight coordinator for MoneyLens refresh token rotation.
 * - Serializes refresh calls via [Mutex] so concurrent callers for the same login share one rotation.
 * - Never auto-retries POST /api/auth/refresh on IOException/429/5xx to prevent token reuse revocation.
 * - Executes the in-flight rotation + store update inside [NonCancellable] so cancelling a UI scope
 *   after sending a refresh request never drops the newly rotated refresh token.
 * - Checks epoch & loginId before and after network I/O so late refreshes after logout/account switch are discarded.
 */
open class SessionRefreshCoordinator(
    private val apiProvider: () -> AuthApi = { ApiClient.authApi },
    private val snapshotProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() },
    private val nowMillisProvider: () -> Long = { System.currentTimeMillis() }
) {
    private val mutex = Mutex()

    suspend fun refresh(staleSnapshot: AuthSessionSnapshot): SessionRefreshResult = mutex.withLock {
        val current = snapshotProvider()
            ?: return@withLock SessionRefreshResult.SessionChanged

        if (!current.sameLogin(staleSnapshot)) {
            return@withLock SessionRefreshResult.SessionChanged
        }

        // Another caller already rotated the token for this exact login while we waited on the mutex.
        if (current.accessToken != staleSnapshot.accessToken &&
            !current.isAccessExpired(nowMillisProvider())
        ) {
            return@withLock SessionRefreshResult.Refreshed(current)
        }

        val refreshToken = current.refreshToken?.takeIf { it.isNotBlank() }
            ?: return@withLock SessionRefreshResult.AuthenticationRequired

        val expectedEpoch = current.epoch
        val expectedLoginId = current.loginId

        val outcome = withContext(NonCancellable) {
            try {
                val response = apiProvider().refresh(RefreshRequestDto(refreshToken = refreshToken))
                if (!response.isSuccessful) {
                    response.errorBody()?.close()
                    val after = snapshotProvider()
                    if (after == null || !after.sameLogin(staleSnapshot)) {
                        return@withContext SessionRefreshResult.SessionChanged
                    }
                    return@withContext when (response.code()) {
                        400, 401 -> {
                            AuthSessionStore.clearIfMatches(expectedEpoch, expectedLoginId)
                            SessionRefreshResult.AuthenticationRequired
                        }
                        else -> SessionRefreshResult.ServerError(response.code())
                    }
                }

                val body = response.body()
                if (body == null ||
                    body.accessToken.isBlank() ||
                    body.refreshToken.isBlank() ||
                    body.tokenType != "Bearer" ||
                    body.expiresIn !in 1..86400
                ) {
                    AuthSessionStore.clearIfMatches(expectedEpoch, expectedLoginId)
                    return@withContext SessionRefreshResult.AuthenticationRequired
                }

                val updated = AuthSessionStore.updateRefreshedIfEpoch(
                    expectedEpoch = expectedEpoch,
                    expectedLoginId = expectedLoginId,
                    accessToken = body.accessToken,
                    expiresInSeconds = body.expiresIn,
                    refreshToken = body.refreshToken
                ) ?: return@withContext SessionRefreshResult.SessionChanged

                SessionRefreshResult.Refreshed(updated)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                SessionRefreshResult.NetworkError
            } catch (_: Exception) {
                SessionRefreshResult.ServerError(500)
            }
        }

        currentCoroutineContext().ensureActive()
        return@withLock outcome
    }
}

object DefaultSessionRefreshCoordinator : SessionRefreshCoordinator()
