package com.moneylens.app.data.auth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class AuthenticatedUser(
    val userId: String,
    val fullName: String,
    val email: String
)

// Identity distinguishes two logins even for the same account, while loginId stays constant across refreshes of the same login.
// Never includes tokens in toString().
class AuthSessionSnapshot internal constructor(
    internal val accessToken: String,
    val userId: String,
    internal val expiresAtMillis: Long,
    internal val refreshToken: String? = null,
    internal val loginId: Long = nextLoginId.getAndIncrement(),
    internal val epoch: Long = AuthSessionStore.currentEpoch()
) {
    internal fun isAccessExpired(nowMillis: Long = System.currentTimeMillis()): Boolean =
        nowMillis >= expiresAtMillis

    internal fun hasRefreshToken(): Boolean = !refreshToken.isNullOrBlank()

    internal fun sameLogin(other: AuthSessionSnapshot?): Boolean =
        other != null && loginId == other.loginId

    override fun toString(): String = "AuthSessionSnapshot(userId=$userId, loginId=$loginId)"

    private companion object {
        val nextLoginId = java.util.concurrent.atomic.AtomicLong(1L)
    }
}

object AuthSessionStore {
    private var sessionRevision by mutableStateOf(0L)
    private var sessionEpoch: Long = 0L

    @Volatile
    private var session: AuthSessionSnapshot? = null

    // Thông tin tài khoản để giao diện Compose theo dõi
    var currentUser by mutableStateOf<AuthenticatedUser?>(null)
        private set

    @Synchronized
    fun beginAuthAttempt(): Long {
        session = null
        sessionRevision++
        sessionEpoch++
        currentUser = null
        return sessionEpoch
    }

    @Synchronized
    fun currentEpoch(): Long = sessionEpoch

    @Synchronized
    fun save(
        accessToken: String,
        userId: String,
        fullName: String,
        email: String,
        expiresInSeconds: Long,
        refreshToken: String? = null
    ) {
        saveInternal(accessToken, userId, fullName, email, expiresInSeconds, refreshToken)
    }

    @Synchronized
    fun saveIfEpoch(
        expectedEpoch: Long,
        accessToken: String,
        userId: String,
        fullName: String,
        email: String,
        expiresInSeconds: Long,
        refreshToken: String? = null
    ): Boolean {
        if (sessionEpoch != expectedEpoch) return false
        saveInternal(accessToken, userId, fullName, email, expiresInSeconds, refreshToken)
        return true
    }

    private fun saveInternal(
        accessToken: String,
        userId: String,
        fullName: String,
        email: String,
        expiresInSeconds: Long,
        refreshToken: String?
    ) {
        require(accessToken.isNotBlank())
        require(expiresInSeconds in 1..86400)

        sessionEpoch++
        val newEpoch = sessionEpoch
        session = AuthSessionSnapshot(
            accessToken = accessToken,
            userId = userId,
            expiresAtMillis = System.currentTimeMillis() +
                    expiresInSeconds * 1000L,
            refreshToken = refreshToken?.takeIf { it.isNotBlank() },
            epoch = newEpoch
        )

        sessionRevision++
        currentUser = AuthenticatedUser(
            userId = userId,
            fullName = fullName.trim(),
            email = email.trim()
        )
    }

    /**
     * Atomically updates rotated tokens only if the session still matches [expectedEpoch] and [expectedLoginId].
     * Discards late responses if logout or account switch occurred while refresh was in-flight.
     */
    @Synchronized
    internal fun updateRefreshedIfEpoch(
        expectedEpoch: Long,
        expectedLoginId: Long,
        accessToken: String,
        expiresInSeconds: Long,
        refreshToken: String
    ): AuthSessionSnapshot? {
        if (sessionEpoch != expectedEpoch) return null
        val current = session ?: return null
        if (current.loginId != expectedLoginId) return null
        require(accessToken.isNotBlank())
        require(refreshToken.isNotBlank())
        require(expiresInSeconds in 1..86400)

        val updated = AuthSessionSnapshot(
            accessToken = accessToken,
            userId = current.userId,
            expiresAtMillis = System.currentTimeMillis() + expiresInSeconds * 1000L,
            refreshToken = refreshToken,
            loginId = current.loginId,
            epoch = expectedEpoch
        )
        session = updated
        sessionRevision++
        return updated
    }

    @Synchronized
    internal fun clearIfMatches(expectedEpoch: Long, expectedLoginId: Long): Boolean {
        val current = session ?: return false
        if (sessionEpoch != expectedEpoch || current.loginId != expectedLoginId) return false
        clear()
        return true
    }

    fun accessTokenOrNull(): String? =
        snapshotOrNull()?.takeUnless { it.isAccessExpired() }?.accessToken

    @Synchronized
    fun snapshotOrNull(nowMillis: Long = System.currentTimeMillis()): AuthSessionSnapshot? {
        sessionRevision // Compose readers observe logout and replacement sessions.
        val current = session ?: return null
        // Legacy stateless sessions (no refresh token) expire locally when access token expires.
        // Refreshable sessions stay available so callers can execute single-flight token refresh.
        if (nowMillis >= current.expiresAtMillis && !current.hasRefreshToken()) {
            clear()
            return null
        }
        return current
    }

    /** Atomically clears the local session and returns any refresh token for server revocation. */
    @Synchronized
    fun clearForLogout(): String? {
        val refresh = session?.refreshToken?.takeIf { it.isNotBlank() }
        session = null
        sessionRevision++
        sessionEpoch++
        currentUser = null
        com.moneylens.app.data.smartsnap.SmartSnapSessionDraftCache.clearAll()
        com.moneylens.app.data.smartsnap.ProductMemoryCache.clearAll()
        com.moneylens.app.data.smartsnap.SnapInboxEvents.notifyChanged()
        return refresh
    }

    @Synchronized
    fun clear() {
        session = null
        sessionRevision++
        sessionEpoch++
        currentUser = null
        com.moneylens.app.data.smartsnap.SmartSnapSessionDraftCache.clearAll()
        com.moneylens.app.data.smartsnap.ProductMemoryCache.clearAll()
        com.moneylens.app.data.smartsnap.SnapInboxEvents.notifyChanged()
    }
}