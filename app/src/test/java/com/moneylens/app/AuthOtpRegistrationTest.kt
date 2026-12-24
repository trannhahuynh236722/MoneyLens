package com.moneylens.app

import com.moneylens.app.data.auth.*
import com.moneylens.app.data.remote.auth.*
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
import java.net.SocketTimeoutException

class AuthOtpRegistrationTest {

    open class FakeOtpAuthApi : AuthApi {
        var loginCalls = 0
        var registerCalls = 0
        var logoutCalls = 0
        var requestOtpCalls = 0
        var verifyOtpCalls = 0
        var resendOtpCalls = 0

        var lastRegisterRequest: RegisterRequestDto? = null
        var lastLogoutRequest: LogoutRequestDto? = null
        var lastOtpRegisterRequest: OtpRegisterRequestDto? = null
        var lastOtpVerifyRequest: OtpVerifyRequestDto? = null
        var lastOtpResendRequest: OtpResendRequestDto? = null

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
            Response.success(201, RegisterResponseDto(42L, it.fullName, it.email))
        }

        var logoutHandler: suspend (LogoutRequestDto) -> Response<Unit> = {
            Response.success(204, Unit)
        }

        var requestOtpHandler: suspend (OtpRegisterRequestDto) -> Response<OtpRegisterResponseDto> = {
            Response.success(
                200,
                OtpRegisterResponseDto(
                    registrationId = "reg-uuid-1234-5678-90ab",
                    expiresInSeconds = 300L,
                    message = "Ma xac thuc da duoc gui den email"
                )
            )
        }

        var verifyOtpHandler: suspend (OtpVerifyRequestDto) -> Response<OtpVerifyResponseDto> = {
            Response.success(
                200,
                OtpVerifyResponseDto(
                    status = "VERIFIED",
                    message = "Tai khoan da duoc tao thanh cong",
                    userId = 99L,
                    email = "an@example.com"
                )
            )
        }

        var resendOtpHandler: suspend (OtpResendRequestDto) -> Response<OtpResendResponseDto> = {
            Response.success(
                200,
                OtpResendResponseDto(
                    registrationId = it.registrationId,
                    expiresInSeconds = 300L,
                    cooldownSeconds = 60L,
                    message = "Ma xac thuc moi da duoc gui"
                )
            )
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

        override suspend fun refresh(request: RefreshRequestDto): Response<RefreshResponseDto> =
            throw UnsupportedOperationException()

        override suspend fun requestRegistrationOtp(request: OtpRegisterRequestDto): Response<OtpRegisterResponseDto> {
            requestOtpCalls++
            lastOtpRegisterRequest = request
            return requestOtpHandler(request)
        }

        override suspend fun verifyRegistrationOtp(request: OtpVerifyRequestDto): Response<OtpVerifyResponseDto> {
            verifyOtpCalls++
            lastOtpVerifyRequest = request
            return verifyOtpHandler(request)
        }

        override suspend fun resendRegistrationOtp(request: OtpResendRequestDto): Response<OtpResendResponseDto> {
            resendOtpCalls++
            lastOtpResendRequest = request
            return resendOtpHandler(request)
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

    @After
    fun cleanup() {
        AuthSessionStore.clear()
    }

    @Test
    fun requestOtp_Success_SetsOtpPendingStateAndDoesNotAutoLogin() = runBlocking {
        var capturedMethod = ""
        var capturedPath = ""
        var capturedBody = ""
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
                    .code(200)
                    .message("OK")
                    .body(
                        """{"registrationId":"reg-12345","expiresInSeconds":300,"message":"OTP sent"}"""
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
            val viewModel = AuthViewModel(repo, Dispatchers.Unconfined, RegistrationMode.OTP)

            viewModel.register("  Tran Van B  ", "  tranb@example.com ", "Secret123!", "Secret123!")
            while (viewModel.busy) {
                kotlinx.coroutines.delay(10)
            }

            assertEquals("POST", capturedMethod)
            assertEquals("/api/auth/register/request", capturedPath)
            assertTrue(capturedBody.contains("\"fullName\":\"Tran Van B\""))
            assertTrue(capturedBody.contains("\"email\":\"tranb@example.com\""))
            assertTrue(capturedBody.contains("\"password\":\"Secret123!\""))

            val pending = viewModel.otpPendingState
            assertNotNull(pending)
            assertEquals("reg-12345", pending?.registrationId)
            assertEquals("tranb@example.com", pending?.email)
            assertEquals(300L, pending?.expiresInSeconds)

            // Khong duoc tu dong dang nhap hoac luu token
            assertFalse(viewModel.authenticated)
            assertNull(AuthSessionStore.currentUser)
            assertNull(AuthSessionStore.snapshotOrNull())
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun requestOtp_ValidationFailure_ZeroNetworkCalls() = runBlocking {
        val api = FakeOtpAuthApi()
        val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined, RegistrationMode.OTP)

        viewModel.register(" ", "an@example.com", "12345678", "12345678")
        assertNotNull(viewModel.message)
        viewModel.dismissMessage()

        viewModel.register("An", "invalid-email", "12345678", "12345678")
        assertNotNull(viewModel.message)
        viewModel.dismissMessage()

        viewModel.register("An", "an@example.com", "1234567", "1234567")
        assertNotNull(viewModel.message)
        viewModel.dismissMessage()

        viewModel.register("An", "an@example.com", "12345678", "87654321")
        assertNotNull(viewModel.message)
        viewModel.dismissMessage()

        assertEquals(0, api.requestOtpCalls)
        assertNull(viewModel.otpPendingState)
    }

    @Test
    fun requestOtp_DoubleSubmit_OnlyOneNetworkCallSent() = runBlocking {
        val gate = CompletableDeferred<Response<OtpRegisterResponseDto>>()
        val api = FakeOtpAuthApi().apply {
            requestOtpHandler = { gate.await() }
        }
        val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.IO, RegistrationMode.OTP)

        viewModel.register("Nguyen Van A", "an@example.com", "12345678", "12345678")
        assertTrue(viewModel.busy)

        // Second tap while busy must be ignored
        viewModel.register("Nguyen Van A", "an@example.com", "12345678", "12345678")
        kotlinx.coroutines.delay(50)
        assertEquals(1, api.requestOtpCalls)

        gate.complete(Response.success(OtpRegisterResponseDto("reg-abc", 300L, "OK")))
        kotlinx.coroutines.delay(50)

        assertEquals(1, api.requestOtpCalls)
        assertNotNull(viewModel.otpPendingState)
        assertFalse(viewModel.busy)
    }

    @Test
    fun requestOtp_NetworkTimeout_DoesNotAutoRetryAndReportsError() = runBlocking {
        var attempts = 0
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .addInterceptor {
                attempts++
                throw IOException("Simulated network timeout")
            }.build()

        try {
            val api = Retrofit.Builder()
                .baseUrl("http://localhost/")
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(AuthApi::class.java)

            val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined, RegistrationMode.OTP)
            viewModel.register("An", "an@example.com", "12345678", "12345678")
            while (viewModel.busy) {
                kotlinx.coroutines.delay(10)
            }

            assertEquals(1, attempts)
            assertNull(viewModel.otpPendingState)
            assertNotNull(viewModel.message)
            assertTrue(viewModel.message?.contains("kết nối") == true)
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun verifyOtp_Success_SetsVerifiedUserAndDoesNotCreateLocalSession() = runBlocking {
        var capturedMethod = ""
        var capturedPath = ""
        var capturedBody = ""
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
                    .code(200)
                    .message("OK")
                    .body(
                        """{"status":"VERIFIED","message":"Thanh cong","userId":88,"email":"an@example.com"}"""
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

            val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined)
            viewModel.verifyOtp("reg-12345", "123456")
            while (viewModel.busy) {
                kotlinx.coroutines.delay(10)
            }

            assertEquals("POST", capturedMethod)
            assertEquals("/api/auth/register/verify", capturedPath)
            assertTrue(capturedBody.contains("\"registrationId\":\"reg-12345\""))
            assertTrue(capturedBody.contains("\"otp\":\"123456\""))

            val verified = viewModel.verifiedUser
            assertNotNull(verified)
            assertEquals("88", verified?.userId)
            assertEquals("an@example.com", verified?.email)

            // Khong tu dong tao access token hoac phien dang nhap
            assertFalse(viewModel.authenticated)
            assertNull(AuthSessionStore.currentUser)
            assertNull(AuthSessionStore.snapshotOrNull())
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun verifyOtp_ValidationFailure_ZeroNetworkCalls() = runBlocking {
        val api = FakeOtpAuthApi()
        val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined)

        viewModel.verifyOtp("reg-123", "")
        assertNotNull(viewModel.message)
        viewModel.dismissMessage()

        viewModel.verifyOtp("reg-123", "12345") // 5 digits
        assertNotNull(viewModel.message)
        viewModel.dismissMessage()

        viewModel.verifyOtp("reg-123", "1234567") // 7 digits
        assertNotNull(viewModel.message)
        viewModel.dismissMessage()

        viewModel.verifyOtp("reg-123", "12a456") // non digit
        assertNotNull(viewModel.message)

        assertEquals(0, api.verifyOtpCalls)
        assertNull(viewModel.verifiedUser)
    }

    @Test
    fun verifyOtp_WrongOtp_ReportsFailureWithRemainingAttempts() = runBlocking {
        val api = FakeOtpAuthApi().apply {
            verifyOtpHandler = {
                Response.error(
                    400,
                    """{"message":"Ma xac thuc khong chinh xac. Ban con 4 lan thu."}"""
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined)
        viewModel.verifyOtp("reg-123", "000000")

        assertEquals(1, api.verifyOtpCalls)
        assertNull(viewModel.verifiedUser)
        assertEquals(4, viewModel.remainingAttempts)
        assertFalse(viewModel.otpLocked)
        assertTrue(viewModel.message?.contains("4 lan thu") == true)
    }

    @Test
    fun verifyOtp_Locked_SetsOtpLockedFlag() = runBlocking {
        val api = FakeOtpAuthApi().apply {
            verifyOtpHandler = {
                Response.error(
                    400,
                    """{"message":"Yeu cau da bi khoa do vuot qua so lan thu"}"""
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined)
        viewModel.verifyOtp("reg-123", "000000")

        assertEquals(1, api.verifyOtpCalls)
        assertNull(viewModel.verifiedUser)
        assertTrue(viewModel.otpLocked)
        assertTrue(viewModel.message?.contains("khoa") == true)
    }

    @Test
    fun verifyOtp_Expired_SetsOtpExpiredFlag() = runBlocking {
        val api = FakeOtpAuthApi().apply {
            verifyOtpHandler = {
                Response.error(
                    400,
                    """{"message":"Ma xac thuc da het han"}"""
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined)
        viewModel.verifyOtp("reg-123", "123456")

        assertEquals(1, api.verifyOtpCalls)
        assertNull(viewModel.verifiedUser)
        assertTrue(viewModel.otpExpired)
        assertTrue(viewModel.message?.contains("het han") == true)
    }

    @Test
    fun resendOtp_Success_SetsResendSuccessState() = runBlocking {
        val api = FakeOtpAuthApi().apply {
            resendOtpHandler = {
                Response.success(
                    OtpResendResponseDto(
                        registrationId = it.registrationId,
                        expiresInSeconds = 300L,
                        cooldownSeconds = 60L,
                        message = "Ma xac thuc moi da duoc gui"
                    )
                )
            }
        }
        val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined)
        viewModel.resendOtp("reg-123")

        assertEquals(1, api.resendOtpCalls)
        val resendState = viewModel.resendSuccessState
        assertNotNull(resendState)
        assertEquals(300L, resendState?.expiresInSeconds)
        assertEquals(60L, resendState?.cooldownSeconds)
    }

    @Test
    fun resendOtp_CooldownActive_ReportsCooldownMessage() = runBlocking {
        val api = FakeOtpAuthApi().apply {
            resendOtpHandler = {
                Response.error(
                    400,
                    """{"message":"Vui long cho 45 giay truoc khi gui lai."}"""
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined)
        viewModel.resendOtp("reg-123")

        assertEquals(1, api.resendOtpCalls)
        assertNull(viewModel.resendSuccessState)
        assertTrue(viewModel.message?.contains("45 giay") == true)
    }

    @Test
    fun resendOtp_NetworkTimeout_ReportsSafeGuidanceWithoutAssumingOldOtpValid() = runBlocking {
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .addInterceptor {
                throw IOException("Network unreachable during resend")
            }.build()

        try {
            val api = Retrofit.Builder()
                .baseUrl("http://localhost/")
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(AuthApi::class.java)

            val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined)
            viewModel.resendOtp("reg-123")
            while (viewModel.busy) {
                kotlinx.coroutines.delay(10)
            }

            assertNull(viewModel.resendSuccessState)
            assertNotNull(viewModel.message)
            // Phai huong dan an toan, khong gia dinh ma cu hay ma moi co hieu luc
            assertTrue(viewModel.message?.contains("kiểm tra email") == true)
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun staleOtpResponseAfterLogoutOrReset_CannotMutateState() = runBlocking {
        val verifyGate = CompletableDeferred<Response<OtpVerifyResponseDto>>()
        val api = FakeOtpAuthApi().apply {
            verifyOtpHandler = { verifyGate.await() }
        }
        val repo = RetrofitAuthRepository(api)
        val viewModel = AuthViewModel(repo, Dispatchers.IO)

        viewModel.verifyOtp("reg-123", "123456")
        kotlinx.coroutines.delay(30)

        // Nguoi dung dang xuat hoac chuyen man hinh truoc khi ket qua xac thuc tra ve
        viewModel.logout()
        kotlinx.coroutines.delay(30)

        verifyGate.complete(
            Response.success(
                OtpVerifyResponseDto("VERIFIED", "Thanh cong", 99L, "an@example.com")
            )
        )
        kotlinx.coroutines.delay(50)

        assertNull(viewModel.verifiedUser)
        assertFalse(viewModel.authenticated)
        assertNull(AuthSessionStore.currentUser)
    }

    @Test
    fun otpFlowNeverModifiesTransactionStoreOrFinanceStore() = runBlocking {
        val (_, txStore, finStore) = setupTestLocalStores()
        val initialTxSnapshot = txStore.transactions.toList()
        val initialFinanceSnapshot = finStore.state

        val api = FakeOtpAuthApi()
        val repo = RetrofitAuthRepository(api)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined, RegistrationMode.OTP)

        // 1. Request OTP
        viewModel.register("Nguyen Van A", "an@example.com", "Secret123!", "Secret123!")
        assertNotNull(viewModel.otpPendingState)

        // 2. Resend OTP
        viewModel.resendOtp("reg-uuid-1234-5678-90ab")
        assertNotNull(viewModel.resendSuccessState)

        // 3. Verify OTP
        viewModel.verifyOtp("reg-uuid-1234-5678-90ab", "123456")
        assertNotNull(viewModel.verifiedUser)

        // Kiem tra du lieu cuc bo hoan toan khong bi thay doi
        assertEquals(initialTxSnapshot, txStore.transactions)
        assertEquals(initialFinanceSnapshot, finStore.state)
        assertEquals(0, txStore.insertCallCount)
        assertEquals(0, txStore.saveCallCount)
        assertEquals(0, txStore.deleteCallCount)
        assertEquals(0, finStore.assignTransactionCallCount)
    }

    @Test
    fun registrationMode_WhenLegacy_DirectsToLegacyRegisterEndpoint() = runBlocking {
        val api = FakeOtpAuthApi()
        val repo = RetrofitAuthRepository(api)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined, RegistrationMode.LEGACY)

        viewModel.register("Nguyen Van A", "an@example.com", "Secret123!", "Secret123!")

        assertEquals(1, api.registerCalls)
        assertEquals(0, api.requestOtpCalls)
        assertEquals("an@example.com", viewModel.registeredEmail)
        assertNull(viewModel.otpPendingState)
    }

    @Test
    fun registrationMode_WhenOtp_DirectsToRequestOtpEndpoint() = runBlocking {
        val api = FakeOtpAuthApi()
        val repo = RetrofitAuthRepository(api)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined, RegistrationMode.OTP)

        viewModel.register("Nguyen Van A", "an@example.com", "Secret123!", "Secret123!")

        assertEquals(0, api.registerCalls)
        assertEquals(1, api.requestOtpCalls)
        assertNull(viewModel.registeredEmail)
        assertNotNull(viewModel.otpPendingState)
    }

    @Test
    fun resendOtp_429WithCooldownMessage_ReturnsCooldownActive() = runBlocking {
        val api = FakeOtpAuthApi().apply {
            resendOtpHandler = {
                Response.error(
                    429,
                    """{"status":429,"error":"Too Many Requests","message":"Vui long doi 42 giay truoc khi yeu cau gui lai ma"}"""
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val repo = RetrofitAuthRepository(api)
        val result = repo.resendRegistrationOtp("reg-123")

        assertTrue(result is OtpResendResult.CooldownActive)
        val cooldown = result as OtpResendResult.CooldownActive
        assertEquals(42L, cooldown.cooldownSeconds)
        assertTrue(cooldown.message.contains("42 giay"))
    }

    @Test
    fun resendOtp_429WithoutCooldownMessage_FallsBackToRateLimitMessage() = runBlocking {
        val api = FakeOtpAuthApi().apply {
            resendOtpHandler = {
                Response.error(
                    429,
                    """{"status":429,"error":"Too Many Requests"}"""
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val repo = RetrofitAuthRepository(api)
        val result = repo.resendRegistrationOtp("reg-123")

        assertTrue(result is OtpResendResult.Failure)
        assertEquals("Bạn thao tác quá nhanh. Vui lòng thử lại sau.", (result as OtpResendResult.Failure).message)
    }

    @Test
    fun requestOtp_SocketTimeout_DoesNotAutoRetryAndReportsTimeoutMessage() = runBlocking {
        var attempts = 0
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .addInterceptor {
                attempts++
                throw SocketTimeoutException("Read timed out")
            }.build()

        try {
            val api = Retrofit.Builder()
                .baseUrl("http://localhost/")
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(AuthApi::class.java)

            val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined, RegistrationMode.OTP)
            viewModel.register("An", "an@example.com", "12345678", "12345678")
            while (viewModel.busy) {
                kotlinx.coroutines.delay(10)
            }

            assertEquals(1, attempts)
            assertNull(viewModel.otpPendingState)
            assertNotNull(viewModel.message)
            assertTrue(viewModel.message?.contains("Hết thời gian chờ") == true)
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }
}
