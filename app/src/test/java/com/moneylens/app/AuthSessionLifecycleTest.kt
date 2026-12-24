package com.moneylens.app

import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.RemoteTransactionState
import com.moneylens.app.data.TransactionOperationResult
import com.moneylens.app.data.auth.AuthResult
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.auth.LogoutResult
import com.moneylens.app.data.auth.RetrofitAuthRepository
import com.moneylens.app.data.auth.SessionRefreshCoordinator
import com.moneylens.app.data.auth.SessionRefreshResult
import com.moneylens.app.data.remote.auth.*
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.IOException
import java.math.BigDecimal
import java.util.concurrent.atomic.AtomicInteger

class AuthSessionLifecycleTest {

    private open class StubAuthApi : AuthApi {
        var refreshCalls = AtomicInteger(0)
        var logoutCalls = AtomicInteger(0)
        var lastRefreshRequest: RefreshRequestDto? = null
        var lastLogoutRequest: LogoutRequestDto? = null

        var googleHandler: suspend (GoogleLoginRequestDto) -> Response<LoginResponseDto> = {
            Response.success(
                LoginResponseDto(
                    userId = 205L,
                    fullName = "Google Session User",
                    email = "google.session@example.com",
                    accessToken = "google-access-0",
                    tokenType = "Bearer",
                    expiresIn = 1800L,
                    refreshToken = "google-refresh-0",
                    refreshExpiresIn = 604800L
                )
            )
        }
        var refreshHandler: suspend (RefreshRequestDto) -> Response<RefreshResponseDto> = {
            Response.success(
                RefreshResponseDto(
                    accessToken = "rotated-access-1",
                    refreshToken = "rotated-refresh-1",
                    tokenType = "Bearer",
                    expiresIn = 1800L,
                    refreshExpiresIn = 604800L
                )
            )
        }
        var logoutHandler: suspend (LogoutRequestDto) -> Response<Unit> = {
            Response.success(204, Unit)
        }

        override suspend fun login(request: LoginRequestDto): Response<LoginResponseDto> =
            throw UnsupportedOperationException()
        override suspend fun loginWithGoogle(request: GoogleLoginRequestDto): Response<LoginResponseDto> =
            googleHandler(request)
        override suspend fun register(request: RegisterRequestDto): Response<RegisterResponseDto> =
            throw UnsupportedOperationException()
        override suspend fun requestRegistrationOtp(request: OtpRegisterRequestDto): Response<OtpRegisterResponseDto> =
            throw UnsupportedOperationException()
        override suspend fun verifyRegistrationOtp(request: OtpVerifyRequestDto): Response<OtpVerifyResponseDto> =
            throw UnsupportedOperationException()
        override suspend fun resendRegistrationOtp(request: OtpResendRequestDto): Response<OtpResendResponseDto> =
            throw UnsupportedOperationException()
        override suspend fun requestPasswordReset(request: PasswordResetRequestDto): Response<PasswordResetRequestResponseDto> =
            throw UnsupportedOperationException()
        override suspend fun verifyPasswordReset(request: PasswordResetVerifyRequestDto): Response<PasswordResetVerifyResponseDto> =
            throw UnsupportedOperationException()
        override suspend fun resendPasswordReset(request: PasswordResetResendRequestDto): Response<PasswordResetResendResponseDto> =
            throw UnsupportedOperationException()
        override suspend fun confirmPasswordReset(request: PasswordResetConfirmRequestDto): Response<PasswordResetConfirmResponseDto> =
            throw UnsupportedOperationException()
        override suspend fun refresh(request: RefreshRequestDto): Response<RefreshResponseDto> {
            refreshCalls.incrementAndGet()
            lastRefreshRequest = request
            return refreshHandler(request)
        }
        override suspend fun logout(request: LogoutRequestDto): Response<Unit> {
            logoutCalls.incrementAndGet()
            lastLogoutRequest = request
            return logoutHandler(request)
        }
    }

    private open class StubTxApi : TransactionApi {
        override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> =
            throw UnsupportedOperationException()
        override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> =
            throw UnsupportedOperationException()
        override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> =
            throw UnsupportedOperationException()
        override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto): Response<TransactionDto> =
            throw UnsupportedOperationException()
        override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> =
            throw UnsupportedOperationException()
    }

    private val sampleRow = TransactionDto(
        101L, 1L, "EXPENSE", "Coffee", BigDecimal("45000.00"),
        null, "2026-11-26T10:00:00", null, "MANUAL"
    )

    @Before
    fun setUp() {
        AuthSessionStore.clear()
    }

    @After
    fun tearDown() {
        AuthSessionStore.clear()
    }

    @Test
    fun dtosAndSnapshotNeverLeakTokensInToString() {
        val loginDto = LoginResponseDto(1L, "Name", "a@b.com", "secret-access", "Bearer", 1800L, "secret-refresh", 604800L)
        val refreshReq = RefreshRequestDto("secret-refresh")
        val refreshRes = RefreshResponseDto("secret-access-2", "secret-refresh-2", "Bearer", 1800L, 604800L)
        val snapshot = AuthSessionSnapshot("secret-access", "1", 9999999999L, "secret-refresh")

        assertFalse(loginDto.toString().contains("secret-access"))
        assertFalse(loginDto.toString().contains("secret-refresh"))
        assertFalse(refreshReq.toString().contains("secret-refresh"))
        assertFalse(refreshRes.toString().contains("secret-access-2"))
        assertFalse(refreshRes.toString().contains("secret-refresh-2"))
        assertFalse(snapshot.toString().contains("secret-access"))
        assertFalse(snapshot.toString().contains("secret-refresh"))
    }

    @Test
    fun legacySessionWithoutRefreshTokenClearsOnExpiry_WhileRefreshableSessionPreservesRefreshToken() {
        AuthSessionStore.save("legacy-jwt", "1", "Legacy", "legacy@example.com", 30, refreshToken = null)
        assertNull(AuthSessionStore.snapshotOrNull(Long.MAX_VALUE))
        assertNull(AuthSessionStore.currentUser)

        AuthSessionStore.save("access-0", "2", "Session", "session@example.com", 30, refreshToken = "refresh-0")
        val preserved = AuthSessionStore.snapshotOrNull(Long.MAX_VALUE)
        assertNotNull(preserved)
        assertTrue(preserved!!.isAccessExpired(Long.MAX_VALUE))
        assertEquals("refresh-0", preserved.refreshToken)
        assertEquals("2", AuthSessionStore.currentUser?.userId)
    }

    @Test
    fun concurrentRefreshCallersExecuteSingleFlightAndShareRotatedSession() = runBlocking {
        val api = StubAuthApi()
        val gate = CompletableDeferred<Unit>()
        api.refreshHandler = { req ->
            assertEquals("refresh-0", req.refreshToken)
            gate.await()
            Response.success(
                RefreshResponseDto("access-1", "refresh-1", "Bearer", 1800L, 604800L)
            )
        }

        AuthSessionStore.save("access-0", "10", "User", "u@example.com", 1, refreshToken = "refresh-0")
        val stale = AuthSessionStore.snapshotOrNull()!!
        val coordinator = SessionRefreshCoordinator(apiProvider = { api })

        val r1 = async(Dispatchers.IO) { coordinator.refresh(stale) }
        val r2 = async(Dispatchers.IO) { coordinator.refresh(stale) }
        delay(40)
        gate.complete(Unit)

        val results = awaitAll(r1, r2)
        assertEquals(1, api.refreshCalls.get())
        assertTrue(results[0] is SessionRefreshResult.Refreshed)
        assertTrue(results[1] is SessionRefreshResult.Refreshed)
        val snap0 = (results[0] as SessionRefreshResult.Refreshed).snapshot
        val snap1 = (results[1] as SessionRefreshResult.Refreshed).snapshot
        assertEquals("access-1", snap0.accessToken)
        assertEquals("access-1", snap1.accessToken)
        assertEquals("refresh-1", AuthSessionStore.snapshotOrNull()?.refreshToken)
        assertTrue(stale.sameLogin(snap0))
    }

    @Test
    fun lateRefreshCompletingAfterLogoutIsDiscarded() = runBlocking {
        val api = StubAuthApi()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        api.refreshHandler = {
            started.complete(Unit)
            release.await()
            Response.success(RefreshResponseDto("late-access", "late-refresh", "Bearer", 1800L, 604800L))
        }

        AuthSessionStore.save("access-0", "10", "User", "u@example.com", 30, refreshToken = "refresh-0")
        val stale = AuthSessionStore.snapshotOrNull()!!
        val coordinator = SessionRefreshCoordinator(apiProvider = { api })

        val job = async(Dispatchers.IO) { coordinator.refresh(stale) }
        started.await()
        val revokedToken = AuthSessionStore.clearForLogout()
        assertEquals("refresh-0", revokedToken)
        release.complete(Unit)

        val result = job.await()
        assertEquals(SessionRefreshResult.SessionChanged, result)
        assertNull(AuthSessionStore.currentUser)
        assertNull(AuthSessionStore.snapshotOrNull())
    }

    @Test
    fun lateRefreshCompletingAfterAccountSwitchDoesNotOverwriteNewAccount() = runBlocking {
        val api = StubAuthApi()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        api.refreshHandler = {
            started.complete(Unit)
            release.await()
            Response.success(RefreshResponseDto("userA-late-access", "userA-late-refresh", "Bearer", 1800L, 604800L))
        }

        AuthSessionStore.save("userA-access", "10", "User A", "a@example.com", 30, refreshToken = "userA-refresh")
        val staleUserA = AuthSessionStore.snapshotOrNull()!!
        val coordinator = SessionRefreshCoordinator(apiProvider = { api })

        val job = async(Dispatchers.IO) { coordinator.refresh(staleUserA) }
        started.await()

        // Switch to User B
        AuthSessionStore.save("userB-access", "20", "User B", "b@example.com", 1800, refreshToken = "userB-refresh")
        release.complete(Unit)

        val result = job.await()
        assertEquals(SessionRefreshResult.SessionChanged, result)
        assertEquals("20", AuthSessionStore.currentUser?.userId)
        assertEquals("userB-access", AuthSessionStore.snapshotOrNull()?.accessToken)
        assertEquals("userB-refresh", AuthSessionStore.snapshotOrNull()?.refreshToken)
    }

    @Test
    fun refreshNetworkErrorDoesNotAutoRetryPost() = runBlocking {
        val okHttpCalls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .addInterceptor {
                okHttpCalls.incrementAndGet()
                throw IOException("Network timeout")
            }
            .build()
        try {
            val api = Retrofit.Builder()
                .baseUrl("http://localhost/")
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(AuthApi::class.java)
            AuthSessionStore.save("access-0", "10", "User", "u@example.com", 30, refreshToken = "refresh-0")
            val stale = AuthSessionStore.snapshotOrNull()!!
            val result = SessionRefreshCoordinator(apiProvider = { api }).refresh(stale)

            assertEquals(SessionRefreshResult.NetworkError, result)
            assertEquals(1, okHttpCalls.get())
            // Refresh token stays intact so user/caller isn't logged out unnecessarily on transient offline
            assertNotNull(AuthSessionStore.snapshotOrNull())
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun refresh401ClearsSessionAndReturnsAuthenticationRequired() = runBlocking {
        val api = StubAuthApi().apply {
            refreshHandler = { Response.error(401, "{}".toResponseBody("application/json".toMediaType())) }
        }
        AuthSessionStore.save("access-0", "10", "User", "u@example.com", 30, refreshToken = "refresh-0")
        val stale = AuthSessionStore.snapshotOrNull()!!
        val result = SessionRefreshCoordinator(apiProvider = { api }).refresh(stale)

        assertEquals(SessionRefreshResult.AuthenticationRequired, result)
        assertNull(AuthSessionStore.snapshotOrNull())
        assertNull(AuthSessionStore.currentUser)
    }

    @Test
    fun googleSessionSeparatesGoogleIdTokenFromMoneyLensTokensAndSupportsRefreshAndLogout() = runBlocking {
        val api = StubAuthApi()
        val authRepo = RetrofitAuthRepository(api)

        val loginResult = authRepo.loginWithGoogle("google-id-token-xyz")
        assertTrue(loginResult is AuthResult.Authenticated)
        val initialSnap = AuthSessionStore.snapshotOrNull()!!
        assertEquals("google-access-0", initialSnap.accessToken)
        assertEquals("google-refresh-0", initialSnap.refreshToken)
        assertNotEquals("google-id-token-xyz", initialSnap.refreshToken)
        assertNotEquals("google-id-token-xyz", initialSnap.accessToken)

        val refreshResult = authRepo.refreshSession()
        assertTrue(refreshResult is SessionRefreshResult.Refreshed)
        assertEquals("rotated-access-1", AuthSessionStore.snapshotOrNull()?.accessToken)
        assertEquals("rotated-refresh-1", AuthSessionStore.snapshotOrNull()?.refreshToken)
        assertEquals("google-refresh-0", api.lastRefreshRequest?.refreshToken)

        val logoutResult = authRepo.logout()
        assertEquals(LogoutResult.Revoked, logoutResult)
        assertEquals("rotated-refresh-1", api.lastLogoutRequest?.refreshToken)
        assertNull(AuthSessionStore.snapshotOrNull())
        assertNull(AuthSessionStore.currentUser)
    }

    @Test
    fun remoteRepositoryRefreshesProactivelyWhenExpiredAndRetriesOnceOn401WithoutLooping() = runBlocking {
        val authApi = StubAuthApi()
        val coordinator = SessionRefreshCoordinator(apiProvider = { authApi })

        // 1. Proactive refresh before GET when access token is expired
        AuthSessionStore.save("expired-access", "10", "User", "u@example.com", 30, refreshToken = "refresh-0")
        var observedHeaders = mutableListOf<String>()
        val txApi1 = object : StubTxApi() {
            override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> {
                observedHeaders.add(authorization)
                return Response.success(listOf(sampleRow))
            }
        }
        val repo1 = RemoteTransactionRepository(
            api = txApi1,
            sessionProvider = { AuthSessionStore.snapshotOrNull(Long.MAX_VALUE) },
            sessionRefresher = { coordinator.refresh(it) },
            nowMillisProvider = { Long.MAX_VALUE }
        )
        val state1 = repo1.load()
        assertTrue(state1 is RemoteTransactionState.Success)
        assertEquals(listOf("Bearer rotated-access-1"), observedHeaders)
        assertEquals(1, authApi.refreshCalls.get())

        // 2. Reactive 401 -> single refresh -> single retry succeeds
        AuthSessionStore.save("revoked-or-stale-access", "10", "User", "u@example.com", 1800, refreshToken = "refresh-a")
        observedHeaders = mutableListOf()
        authApi.refreshCalls.set(0)
        authApi.refreshHandler = {
            Response.success(RefreshResponseDto("fresh-access-2", "refresh-b", "Bearer", 1800L, 604800L))
        }
        val txApi2 = object : StubTxApi() {
            override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> {
                observedHeaders.add(authorization)
                return if (authorization == "Bearer revoked-or-stale-access") {
                    Response.error(401, "".toResponseBody())
                } else {
                    Response.success(listOf(sampleRow))
                }
            }
        }
        val repo2 = RemoteTransactionRepository(
            api = txApi2,
            sessionProvider = { AuthSessionStore.snapshotOrNull() },
            sessionRefresher = { coordinator.refresh(it) }
        )
        val state2 = repo2.load()
        assertTrue(state2 is RemoteTransactionState.Success)
        assertEquals(listOf("Bearer revoked-or-stale-access", "Bearer fresh-access-2"), observedHeaders)
        assertEquals(1, authApi.refreshCalls.get())

        // 3. Anti-infinite-loop: if retry STILL returns 401, stop after 1 refresh
        AuthSessionStore.save("bad-access", "10", "User", "u@example.com", 1800, refreshToken = "refresh-c")
        authApi.refreshCalls.set(0)
        var txCalls = 0
        val txApi3 = object : StubTxApi() {
            override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> {
                txCalls++
                return Response.error(401, "".toResponseBody())
            }
        }
        val repo3 = RemoteTransactionRepository(
            api = txApi3,
            sessionProvider = { AuthSessionStore.snapshotOrNull() },
            sessionRefresher = { coordinator.refresh(it) }
        )
        assertEquals(RemoteTransactionState.AuthenticationRequired, repo3.load())
        assertEquals(1, authApi.refreshCalls.get())
        assertEquals(2, txCalls)
    }

    @Test
    fun http403DoesNotTriggerRefresh() = runBlocking {
        val authApi = StubAuthApi()
        val coordinator = SessionRefreshCoordinator(apiProvider = { authApi })
        AuthSessionStore.save("valid-access", "10", "User", "u@example.com", 1800, refreshToken = "refresh-0")

        val txApi = object : StubTxApi() {
            override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> =
                Response.error(403, "".toResponseBody())
        }
        val repo = RemoteTransactionRepository(
            api = txApi,
            sessionProvider = { AuthSessionStore.snapshotOrNull() },
            sessionRefresher = { coordinator.refresh(it) }
        )
        val result = repo.getTransaction(101L)
        assertEquals(TransactionOperationResult.Forbidden, result)
        assertEquals(0, authApi.refreshCalls.get())
    }

    @Test
    fun cancellingCallerDuringInFlightRefreshPreservesRotatedTokenForNextCaller() = runBlocking {
        val api = StubAuthApi()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        api.refreshHandler = { req ->
            assertEquals("refresh-0", req.refreshToken)
            started.complete(Unit)
            release.await()
            Response.success(RefreshResponseDto("access-1", "refresh-1", "Bearer", 1800L, 604800L))
        }

        AuthSessionStore.save("access-0", "10", "User", "u@example.com", 1, refreshToken = "refresh-0")
        val stale = AuthSessionStore.snapshotOrNull()!!
        val coordinator = SessionRefreshCoordinator(apiProvider = { api })

        val job1 = async(Dispatchers.IO) { coordinator.refresh(stale) }
        started.await()
        // Cancel the UI caller while HTTP /api/auth/refresh is already in-flight on the backend.
        job1.cancel()
        release.complete(Unit)
        try {
            job1.await()
            fail("Cancelled caller should not continue with stale UI continuation")
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Expected for cancelled caller
        }

        // Rotated token MUST be preserved in AuthSessionStore, and next caller reuses it with 0 extra refresh calls.
        assertEquals("access-1", AuthSessionStore.snapshotOrNull()?.accessToken)
        assertEquals("refresh-1", AuthSessionStore.snapshotOrNull()?.refreshToken)
        val next = coordinator.refresh(stale)
        assertTrue(next is SessionRefreshResult.Refreshed)
        assertEquals("access-1", (next as SessionRefreshResult.Refreshed).snapshot.accessToken)
        assertEquals(1, api.refreshCalls.get())
    }
}
