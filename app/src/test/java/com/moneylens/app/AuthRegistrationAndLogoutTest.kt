package com.moneylens.app

import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.RemoteTransactionState
import com.moneylens.app.data.auth.*
import com.moneylens.app.data.remote.auth.*
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import com.moneylens.app.ui.screens.auth.AuthViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.IOException

class AuthRegistrationAndLogoutTest {

    open class FakeAuthApi : AuthApi {
        var loginCalls = 0
        var registerCalls = 0
        var logoutCalls = 0
        var lastRegisterRequest: RegisterRequestDto? = null
        var lastLogoutRequest: LogoutRequestDto? = null

        var loginHandler: suspend (LoginRequestDto) -> Response<LoginResponseDto> = {
            Response.success(
                LoginResponseDto(
                    userId = 10L,
                    fullName = "Nguyen Van A",
                    email = it.email,
                    accessToken = "jwt-token-10",
                    tokenType = "Bearer",
                    expiresIn = 1800L,
                    refreshToken = "refresh-token-10",
                    refreshExpiresIn = 604800L
                )
            )
        }

        var registerHandler: suspend (RegisterRequestDto) -> Response<RegisterResponseDto> = {
            Response.success(
                201,
                RegisterResponseDto(userId = 42L, fullName = it.fullName, email = it.email)
            )
        }

        var logoutHandler: suspend (LogoutRequestDto) -> Response<Unit> = {
            Response.success(204, Unit)
        }

        override suspend fun login(request: LoginRequestDto): Response<LoginResponseDto> {
            loginCalls++
            return loginHandler(request)
        }

        override suspend fun register(request: RegisterRequestDto): Response<RegisterResponseDto> {
            registerCalls++
            lastRegisterRequest = request
            return registerHandler(request)
        }

        override suspend fun logout(request: LogoutRequestDto): Response<Unit> {
            logoutCalls++
            lastLogoutRequest = request
            return logoutHandler(request)
        }

        override suspend fun refresh(request: RefreshRequestDto): Response<RefreshResponseDto> {
            return Response.success(
                RefreshResponseDto(
                    accessToken = "refreshed-jwt-token-10",
                    refreshToken = "refresh-token-10-next",
                    tokenType = "Bearer",
                    expiresIn = 1800L,
                    refreshExpiresIn = 604800L
                )
            )
        }

        override suspend fun requestRegistrationOtp(request: OtpRegisterRequestDto): Response<OtpRegisterResponseDto> {
            return Response.success(OtpRegisterResponseDto("reg-legacy", 300L, "OK"))
        }

        override suspend fun verifyRegistrationOtp(request: OtpVerifyRequestDto): Response<OtpVerifyResponseDto> {
            return Response.success(OtpVerifyResponseDto("VERIFIED", "OK", 42L, "legacy@example.com"))
        }

        override suspend fun resendRegistrationOtp(request: OtpResendRequestDto): Response<OtpResendResponseDto> {
            return Response.success(OtpResendResponseDto("reg-legacy", 300L, 60L, "OK"))
        }

        override suspend fun requestPasswordReset(request: PasswordResetRequestDto): Response<PasswordResetRequestResponseDto> {
            return Response.success(PasswordResetRequestResponseDto("reset-stub", 300L, 60L, "OK"))
        }

        override suspend fun verifyPasswordReset(request: PasswordResetVerifyRequestDto): Response<PasswordResetVerifyResponseDto> {
            return Response.success(PasswordResetVerifyResponseDto("token-stub", "OK"))
        }

        override suspend fun resendPasswordReset(request: PasswordResetResendRequestDto): Response<PasswordResetResendResponseDto> {
            return Response.success(PasswordResetResendResponseDto("reset-stub", 300L, 60L, "OK"))
        }

        override suspend fun confirmPasswordReset(request: PasswordResetConfirmRequestDto): Response<PasswordResetConfirmResponseDto> {
            return Response.success(PasswordResetConfirmResponseDto("SUCCESS", "OK"))
        }

        override suspend fun loginWithGoogle(request: GoogleLoginRequestDto): Response<LoginResponseDto> {
            return Response.success(
                LoginResponseDto(
                    userId = 88L,
                    fullName = "Google User",
                    email = "google@example.com",
                    accessToken = "jwt-google-88",
                    tokenType = "Bearer",
                    expiresIn = 1800L
                )
            )
        }
    }

    @org.junit.Before
    fun setup() {
        AuthConfiguration.registrationMode = RegistrationMode.LEGACY
    }

    @After
    fun cleanup() {
        AuthSessionStore.clear()
        AuthConfiguration.registrationMode = RegistrationMode.OTP
    }

    @Test
    fun registerSuccessViaRetrofitSendsExpectedContractAndDoesNotAutoLogin() = runBlocking {
        var capturedMethod = ""
        var capturedPath = ""
        var capturedBody = ""
        val done = CompletableDeferred<Unit>()
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .addInterceptor { chain ->
                val req = chain.request()
                capturedMethod = req.method
                capturedPath = req.url.encodedPath
                val buffer = Buffer()
                req.body?.writeTo(buffer)
                capturedBody = buffer.readUtf8()
                okhttp3.Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(201)
                    .message("Created")
                    .body(
                        """{"userId":42,"fullName":"Nguyen Van A","email":"an@example.com"}"""
                            .toResponseBody("application/json".toMediaType())
                    )
                    .build()
            }.build()
        try {
            val api = Retrofit.Builder()
                .baseUrl("http://localhost/")
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(AuthApi::class.java)
            val repo = RetrofitAuthRepository(api)
            val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

            viewModel.register("  Nguyen Van A  ", "  an@example.com ", "Secret123!", "Secret123!")
            while (viewModel.busy) {
                kotlinx.coroutines.delay(10)
            }
            done.complete(Unit)

            assertEquals("POST", capturedMethod)
            assertEquals("/api/auth/register", capturedPath)
            assertTrue(capturedBody.contains("\"fullName\":\"Nguyen Van A\""))
            assertTrue(capturedBody.contains("\"email\":\"an@example.com\""))
            assertTrue(capturedBody.contains("\"password\":\"Secret123!\""))
            assertEquals("an@example.com", viewModel.registeredEmail)
            assertFalse(viewModel.authenticated)
            assertNull(AuthSessionStore.currentUser)
            assertNull(AuthSessionStore.snapshotOrNull())
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun registrationValidationFailureMakesZeroNetworkCalls() = runBlocking {
        val api = FakeAuthApi()
        val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined)

        viewModel.register(" ", "an@example.com", "12345678", "12345678")
        assertNotNull(viewModel.message)
        viewModel.dismissMessage()

        viewModel.register("An", "invalid-email", "12345678", "12345678")
        assertNotNull(viewModel.message)
        viewModel.dismissMessage()

        viewModel.register("An", "an@example.com", "1234567", "1234567")
        assertNotNull(viewModel.message)
        viewModel.dismissMessage()

        val over72Utf8 = "á".repeat(37) // 74 UTF-8 bytes
        viewModel.register("An", "an@example.com", over72Utf8, over72Utf8)
        assertNotNull(viewModel.message)
        viewModel.dismissMessage()

        viewModel.register("An", "an@example.com", "12345678", "87654321")
        assertNotNull(viewModel.message)
        viewModel.dismissMessage()

        viewModel.register("A".repeat(121), "an@example.com", "12345678", "12345678")
        assertNotNull(viewModel.message)

        assertEquals(0, api.registerCalls)
        assertNull(viewModel.registeredEmail)
        assertFalse(viewModel.authenticated)
    }

    @Test
    fun duplicateEmailAndErrorStatusCodesReturnFailuresWithoutNavigation() = runBlocking {
        val api = FakeAuthApi()
        val repo = RetrofitAuthRepository(api)

        // 409 Conflict
        api.registerHandler = { Response.error(409, "{}".toResponseBody("application/json".toMediaType())) }
        val vm409 = AuthViewModel(repo, Dispatchers.Unconfined)
        vm409.register("An", "dup@example.com", "12345678", "12345678")
        assertTrue(vm409.message?.contains("đăng ký") == true)
        assertNull(vm409.registeredEmail)
        assertFalse(vm409.authenticated)

        // 400 Bad Request
        api.registerHandler = { Response.error(400, "{}".toResponseBody("application/json".toMediaType())) }
        val vm400 = AuthViewModel(repo, Dispatchers.Unconfined)
        vm400.register("An", "bad@example.com", "12345678", "12345678")
        assertNotNull(vm400.message)
        assertNull(vm400.registeredEmail)

        // 429 Too Many Requests
        api.registerHandler = { Response.error(429, "{}".toResponseBody("application/json".toMediaType())) }
        val r429 = repo.register("An", "rate@example.com", "12345678")
        assertTrue(r429 is AuthResult.Failure)

        // 500 Server Error
        api.registerHandler = { Response.error(500, "{}".toResponseBody("application/json".toMediaType())) }
        val vm500 = AuthViewModel(repo, Dispatchers.Unconfined)
        vm500.register("An", "err@example.com", "12345678", "12345678")
        assertTrue(vm500.message?.contains("500") == true)
        assertNull(vm500.registeredEmail)
    }

    @Test
    fun register429IncludesRetryAfterHeaderValue() = runBlocking {
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(429)
                    .message("Too Many Requests")
                    .header("Retry-After", "30")
                    .body("""{"status":429,"error":"Too Many Requests"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }.build()
        try {
            val api = Retrofit.Builder()
                .baseUrl("http://localhost/")
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(AuthApi::class.java)
            val result = RetrofitAuthRepository(api).register("An", "an@example.com", "12345678")
            assertTrue(result is AuthResult.Failure)
            assertTrue((result as AuthResult.Failure).message.contains("30"))
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun doubleSubmitRegisterOnlySendsOnePostRequest() = runBlocking {
        val gate = CompletableDeferred<Response<RegisterResponseDto>>()
        val api = FakeAuthApi().apply {
            registerHandler = { gate.await() }
        }
        val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.IO)

        viewModel.register("Nguyen Van A", "an@example.com", "12345678", "12345678")
        assertTrue(viewModel.busy)
        // Second tap while busy must be ignored
        viewModel.register("Nguyen Van A", "an@example.com", "12345678", "12345678")
        // Give IO dispatcher a moment to invoke api
        kotlinx.coroutines.delay(50)
        assertEquals(1, api.registerCalls)

        gate.complete(Response.success(201, RegisterResponseDto(99L, "Nguyen Van A", "an@example.com")))
        kotlinx.coroutines.delay(50)

        assertEquals(1, api.registerCalls)
        assertEquals("an@example.com", viewModel.registeredEmail)
        assertFalse(viewModel.busy)
    }

    @Test
    fun networkErrorDuringRegisterDoesNotAutoRetry() = runBlocking {
        var okHttpAttempts = 0
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .addInterceptor {
                okHttpAttempts++
                throw IOException("Simulated connection timeout")
            }.build()
        try {
            val api = Retrofit.Builder()
                .baseUrl("http://localhost/")
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(AuthApi::class.java)
            val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined)

            viewModel.register("An", "an@example.com", "12345678", "12345678")
            while (viewModel.busy) {
                kotlinx.coroutines.delay(10)
            }

            assertEquals(1, okHttpAttempts)
            assertNull(viewModel.registeredEmail)
            assertFalse(viewModel.authenticated)
            assertNotNull(viewModel.message)
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun logoutSuccessWithSessionTokenRevokesOnBackendAndClearsLocalSession() = runBlocking {
        val api = FakeAuthApi()
        val repo = RetrofitAuthRepository(api)
        val loginRes = repo.login("an@example.com", "password123", true)
        assertTrue(loginRes is AuthResult.Authenticated)
        assertNotNull(AuthSessionStore.currentUser)

        val logoutRes = repo.logout()

        assertEquals(LogoutResult.Revoked, logoutRes)
        assertEquals(1, api.logoutCalls)
        assertEquals("refresh-token-10", api.lastLogoutRequest?.refreshToken)
        assertNull(AuthSessionStore.currentUser)
        assertNull(AuthSessionStore.snapshotOrNull())
    }

    @Test
    fun logoutInLegacyBackendModeClearsLocalSessionAndReportsLimitationWithoutHttpCall() = runBlocking {
        val api = FakeAuthApi().apply {
            loginHandler = {
                Response.success(
                    LoginResponseDto(
                        userId = 10L,
                        fullName = "Legacy User",
                        email = it.email,
                        accessToken = "legacy-jwt",
                        tokenType = "Bearer",
                        expiresIn = 1800L,
                        refreshToken = null,
                        refreshExpiresIn = null
                    )
                )
            }
        }
        val repo = RetrofitAuthRepository(api)
        assertTrue(repo.login("legacy@example.com", "password123", true) is AuthResult.Authenticated)
        assertNotNull(AuthSessionStore.currentUser)

        val logoutRes = repo.logout()

        assertTrue(logoutRes is LogoutResult.LocalOnlyBackendUnsupported)
        assertEquals(0, api.logoutCalls)
        assertNull(AuthSessionStore.currentUser)
        assertNull(AuthSessionStore.snapshotOrNull())
    }

    @Test
    fun logoutWhenNetworkFailsStillClearsLocalSessionAndReportsUnrevokedServer() = runBlocking {
        val api = FakeAuthApi().apply {
            logoutHandler = { throw IOException("Network unreachable") }
        }
        val repo = RetrofitAuthRepository(api)
        assertTrue(repo.login("an@example.com", "password123", true) is AuthResult.Authenticated)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        viewModel.logout()

        assertEquals(1, api.logoutCalls)
        assertNull(AuthSessionStore.currentUser)
        assertNull(AuthSessionStore.snapshotOrNull())
        assertFalse(viewModel.authenticated)
        assertTrue(viewModel.message?.contains("mất kết nối") == true)
    }

    @Test
    fun oldLoginCompletingAfterLogoutCannotRestoreSessionOrAccount() = runBlocking {
        val loginGate = CompletableDeferred<Response<LoginResponseDto>>()
        val api = FakeAuthApi().apply {
            loginHandler = { loginGate.await() }
        }
        val repo = RetrofitAuthRepository(api)
        val viewModel = AuthViewModel(repo, Dispatchers.IO)

        viewModel.login("an@example.com", "password123", true)
        kotlinx.coroutines.delay(30)

        // User triggers logout while login request is still in flight
        viewModel.logout()
        kotlinx.coroutines.delay(30)
        assertNull(AuthSessionStore.currentUser)
        assertFalse(viewModel.authenticated)

        // Old login response finally arrives
        loginGate.complete(
            Response.success(
                LoginResponseDto(
                    userId = 10L,
                    fullName = "Stale User",
                    email = "an@example.com",
                    accessToken = "stale-jwt",
                    tokenType = "Bearer",
                    expiresIn = 1800L,
                    refreshToken = "stale-rt",
                    refreshExpiresIn = 604800L
                )
            )
        )
        kotlinx.coroutines.delay(50)

        assertNull(AuthSessionStore.currentUser)
        assertNull(AuthSessionStore.snapshotOrNull())
        assertFalse(viewModel.authenticated)
    }

    @Test
    fun oldRepositoryLoginCompletingAfterDirectLogoutCannotSaveSession() = runBlocking {
        val loginGate = CompletableDeferred<Response<LoginResponseDto>>()
        val api = FakeAuthApi().apply {
            loginHandler = { loginGate.await() }
        }
        val repo = RetrofitAuthRepository(api)

        val deferredLogin = async(Dispatchers.IO) {
            repo.login("an@example.com", "password123", true)
        }
        kotlinx.coroutines.delay(30)

        // Logout runs while login is in flight
        repo.logout()
        assertNull(AuthSessionStore.currentUser)

        loginGate.complete(
            Response.success(
                LoginResponseDto(
                    userId = 10L,
                    fullName = "Stale User",
                    email = "an@example.com",
                    accessToken = "stale-jwt",
                    tokenType = "Bearer",
                    expiresIn = 1800L,
                    refreshToken = "stale-rt",
                    refreshExpiresIn = 604800L
                )
            )
        )

        val loginResult = deferredLogin.await()
        assertTrue(loginResult is AuthResult.Failure)
        assertNull(AuthSessionStore.currentUser)
        assertNull(AuthSessionStore.snapshotOrNull())
    }

    @Test
    fun oldRemoteTransactionRequestCompletingAfterLogoutDoesNotExposeData() = runBlocking {
        val authApi = FakeAuthApi()
        val authRepo = RetrofitAuthRepository(authApi)
        assertTrue(authRepo.login("an@example.com", "password123", true) is AuthResult.Authenticated)

        val txGate = CompletableDeferred<Response<List<TransactionDto>>>()
        val txApi = object : TransactionApi {
            override suspend fun getTransactions(authorization: String) = txGate.await()
            override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> =
                throw UnsupportedOperationException()
            override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> =
                throw UnsupportedOperationException()
            override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto): Response<TransactionDto> =
                throw UnsupportedOperationException()
            override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> =
                throw UnsupportedOperationException()
        }
        val remoteRepo = RemoteTransactionRepository(txApi)

        val loadJob = async(Dispatchers.IO) { remoteRepo.load() }
        kotlinx.coroutines.delay(30)

        authRepo.logout()
        assertNull(AuthSessionStore.snapshotOrNull())

        txGate.complete(Response.success(emptyList()))
        val loadResult = loadJob.await()

        assertEquals(RemoteTransactionState.SessionChanged, loadResult)
        assertEquals(RemoteTransactionState.AuthenticationRequired, remoteRepo.state)
    }

    @Test
    fun registerAndLogoutNeverModifyTransactionStoreOrFinanceStore() = runBlocking {
        val (_, txStore, finStore) = setupTestLocalStores()
        val initialTxSnapshot = txStore.transactions.toList()
        val initialFinanceSnapshot = finStore.state

        val api = FakeAuthApi()
        val repo = RetrofitAuthRepository(api)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        // Register
        viewModel.register("Nguyen Van A", "an@example.com", "Secret123!", "Secret123!")
        assertEquals("an@example.com", viewModel.registeredEmail)

        // Login then Logout (with network failure as well as success)
        assertTrue(repo.login("an@example.com", "Secret123!", true) is AuthResult.Authenticated)
        assertEquals(LogoutResult.Revoked, repo.logout())

        assertEquals(initialTxSnapshot, txStore.transactions)
        assertEquals(initialFinanceSnapshot, finStore.state)
        assertEquals(0, txStore.insertCallCount)
        assertEquals(0, txStore.saveCallCount)
        assertEquals(0, txStore.deleteCallCount)
        assertEquals(0, finStore.assignTransactionCallCount)
    }
}
