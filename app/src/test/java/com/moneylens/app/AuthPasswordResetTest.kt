package com.moneylens.app

import com.moneylens.app.data.auth.*
import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.auth.*
import com.moneylens.app.ui.screens.auth.AuthViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.net.ConnectException
import java.net.SocketTimeoutException

class AuthPasswordResetTest {

    open class FakePasswordResetAuthApi : AuthApi {
        var requestPasswordResetCalls = 0
        var verifyPasswordResetCalls = 0
        var resendPasswordResetCalls = 0
        var confirmPasswordResetCalls = 0

        var lastRequestPasswordReset: PasswordResetRequestDto? = null
        var lastVerifyPasswordReset: PasswordResetVerifyRequestDto? = null
        var lastResendPasswordReset: PasswordResetResendRequestDto? = null
        var lastConfirmPasswordReset: PasswordResetConfirmRequestDto? = null

        var requestPasswordResetHandler: suspend (PasswordResetRequestDto) -> Response<PasswordResetRequestResponseDto> = {
            Response.success(
                200,
                PasswordResetRequestResponseDto(
                    resetId = "reset-uuid-1111-2222-3333",
                    expiresInSeconds = 300L,
                    cooldownSeconds = 60L,
                    message = "Nếu email tồn tại trong hệ thống, mã xác thực đã được gửi đến hộp thư của bạn."
                )
            )
        }

        var verifyPasswordResetHandler: suspend (PasswordResetVerifyRequestDto) -> Response<PasswordResetVerifyResponseDto> = {
            Response.success(
                200,
                PasswordResetVerifyResponseDto(
                    resetToken = "jwt-reset-token-xyz-123",
                    message = "Mã xác thực hợp lệ."
                )
            )
        }

        var resendPasswordResetHandler: suspend (PasswordResetResendRequestDto) -> Response<PasswordResetResendResponseDto> = {
            Response.success(
                200,
                PasswordResetResendResponseDto(
                    resetId = it.resetId,
                    expiresInSeconds = 300L,
                    cooldownSeconds = 60L,
                    message = "Mã xác thực mới đã được gửi."
                )
            )
        }

        var confirmPasswordResetHandler: suspend (PasswordResetConfirmRequestDto) -> Response<PasswordResetConfirmResponseDto> = {
            Response.success(
                200,
                PasswordResetConfirmResponseDto(
                    status = "SUCCESS",
                    message = "Đặt lại mật khẩu thành công. Vui lòng đăng nhập lại."
                )
            )
        }

        override suspend fun login(request: LoginRequestDto): Response<LoginResponseDto> =
            throw UnsupportedOperationException()

        override suspend fun register(request: RegisterRequestDto): Response<RegisterResponseDto> =
            throw UnsupportedOperationException()

        override suspend fun logout(request: LogoutRequestDto): Response<Unit> =
            throw UnsupportedOperationException()

        override suspend fun refresh(request: RefreshRequestDto): Response<RefreshResponseDto> =
            throw UnsupportedOperationException()

        override suspend fun requestRegistrationOtp(request: OtpRegisterRequestDto): Response<OtpRegisterResponseDto> =
            throw UnsupportedOperationException()

        override suspend fun verifyRegistrationOtp(request: OtpVerifyRequestDto): Response<OtpVerifyResponseDto> =
            throw UnsupportedOperationException()

        override suspend fun resendRegistrationOtp(request: OtpResendRequestDto): Response<OtpResendResponseDto> =
            throw UnsupportedOperationException()

        override suspend fun requestPasswordReset(request: PasswordResetRequestDto): Response<PasswordResetRequestResponseDto> {
            requestPasswordResetCalls++
            lastRequestPasswordReset = request
            return requestPasswordResetHandler(request)
        }

        override suspend fun verifyPasswordReset(request: PasswordResetVerifyRequestDto): Response<PasswordResetVerifyResponseDto> {
            verifyPasswordResetCalls++
            lastVerifyPasswordReset = request
            return verifyPasswordResetHandler(request)
        }

        override suspend fun resendPasswordReset(request: PasswordResetResendRequestDto): Response<PasswordResetResendResponseDto> {
            resendPasswordResetCalls++
            lastResendPasswordReset = request
            return resendPasswordResetHandler(request)
        }

        override suspend fun confirmPasswordReset(request: PasswordResetConfirmRequestDto): Response<PasswordResetConfirmResponseDto> {
            confirmPasswordResetCalls++
            lastConfirmPasswordReset = request
            return confirmPasswordResetHandler(request)
        }

        override suspend fun loginWithGoogle(request: GoogleLoginRequestDto): Response<LoginResponseDto> =
            throw UnsupportedOperationException()
    }

    @After
    fun cleanup() {
        AuthSessionStore.clear()
    }

    @Test
    fun requestPasswordReset_ValidEmail_SetsPwdResetPendingState() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi()
        val repo = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        viewModel.requestPasswordReset("user@example.com")
        while (viewModel.busy) delay(10)

        assertEquals(1, fakeApi.requestPasswordResetCalls)
        assertEquals("user@example.com", fakeApi.lastRequestPasswordReset?.email)
        assertNotNull(viewModel.pwdResetPendingState)
        assertEquals("reset-uuid-1111-2222-3333", viewModel.pwdResetPendingState?.resetId)
        assertEquals("user@example.com", viewModel.pwdResetPendingState?.email)
        assertEquals(300L, viewModel.pwdResetPendingState?.expiresInSeconds)
        assertEquals(60L, viewModel.pwdResetPendingState?.cooldownSeconds)
        assertNull("Session must not be active after request reset", AuthSessionStore.currentUser)
        assertNull("Snapshot must be null after request reset", AuthSessionStore.snapshotOrNull())
    }

    @Test
    fun requestPasswordReset_InvalidEmail_RejectedLocallyWithoutApiCall() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi()
        val repo = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        viewModel.requestPasswordReset("not-an-email")
        while (viewModel.busy) delay(10)

        assertEquals(0, fakeApi.requestPasswordResetCalls)
        assertNull(viewModel.pwdResetPendingState)
        assertEquals("Vui lòng nhập email hợp lệ.", viewModel.message)
    }

    @Test
    fun requestPasswordReset_RateLimited_DisplaysWarningMessage() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi().apply {
            requestPasswordResetHandler = {
                Response.error(
                    429,
                    """{"status":429,"error":"Too Many Requests","message":"Quá nhiều yêu cầu đặt lại mật khẩu"}"""
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val repo = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        viewModel.requestPasswordReset("user@example.com")
        while (viewModel.busy) delay(10)

        assertEquals(1, fakeApi.requestPasswordResetCalls)
        assertNull(viewModel.pwdResetPendingState)
        assertEquals("Bạn thao tác quá nhanh. Vui lòng thử lại sau.", viewModel.message)
    }

    @Test
    fun verifyPasswordReset_ValidOtp_SetsPwdResetVerifiedState() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi()
        val repo = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        viewModel.verifyPasswordResetOtp("reset-uuid-1111-2222-3333", "123456")
        while (viewModel.busy) delay(10)

        assertEquals(1, fakeApi.verifyPasswordResetCalls)
        assertEquals("reset-uuid-1111-2222-3333", fakeApi.lastVerifyPasswordReset?.resetId)
        assertEquals("123456", fakeApi.lastVerifyPasswordReset?.otp)
        assertNotNull(viewModel.pwdResetVerifiedState)
        assertEquals("jwt-reset-token-xyz-123", viewModel.pwdResetVerifiedState?.resetToken)
        assertNull("Session must not be active after OTP verify", AuthSessionStore.currentUser)
    }

    @Test
    fun verifyPasswordReset_InvalidOtpLength_RejectedLocally() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi()
        val repo = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        viewModel.verifyPasswordResetOtp("reset-uuid-1111-2222-3333", "123")
        while (viewModel.busy) delay(10)

        assertEquals(0, fakeApi.verifyPasswordResetCalls)
        assertNull(viewModel.pwdResetVerifiedState)
        assertEquals("Mã OTP phải gồm 6 chữ số.", viewModel.message)
    }

    @Test
    fun verifyPasswordReset_WrongOtp_UpdatesRemainingAttempts() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi().apply {
            verifyPasswordResetHandler = {
                Response.error(
                    400,
                    """{"status":400,"error":"Bad Request","message":"Mã xác thực không chính xác. Bạn còn 4 lần thử.","remainingAttempts":4}"""
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val repo = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        viewModel.verifyPasswordResetOtp("reset-uuid-1111-2222-3333", "999999")
        while (viewModel.busy) delay(10)

        assertEquals(1, fakeApi.verifyPasswordResetCalls)
        assertNull(viewModel.pwdResetVerifiedState)
        assertEquals(4, viewModel.pwdResetRemainingAttempts)
        assertFalse(viewModel.pwdResetLocked)
        assertFalse(viewModel.pwdResetExpired)
    }

    @Test
    fun verifyPasswordReset_Locked_SetsLockedState() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi().apply {
            verifyPasswordResetHandler = {
                Response.error(
                    400,
                    """{"status":400,"error":"Bad Request","message":"Yêu cầu đặt lại mật khẩu đã bị khóa do nhập sai quá nhiều lần.","locked":true}"""
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val repo = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        viewModel.verifyPasswordResetOtp("reset-uuid-1111-2222-3333", "000000")
        while (viewModel.busy) delay(10)

        assertEquals(1, fakeApi.verifyPasswordResetCalls)
        assertNull(viewModel.pwdResetVerifiedState)
        assertTrue(viewModel.pwdResetLocked)
        assertFalse(viewModel.pwdResetExpired)
    }

    @Test
    fun verifyPasswordReset_Expired_SetsExpiredState() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi().apply {
            verifyPasswordResetHandler = {
                Response.error(
                    400,
                    """{"status":400,"error":"Bad Request","message":"Mã xác thực đã hết hạn. Vui lòng yêu cầu mã mới.","expired":true}"""
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val repo = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        viewModel.verifyPasswordResetOtp("reset-uuid-1111-2222-3333", "111111")
        while (viewModel.busy) delay(10)

        assertEquals(1, fakeApi.verifyPasswordResetCalls)
        assertNull(viewModel.pwdResetVerifiedState)
        assertTrue(viewModel.pwdResetExpired)
        assertFalse(viewModel.pwdResetLocked)
    }

    @Test
    fun resendPasswordReset_Success_SetsPwdResetResendState() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi()
        val repo = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        viewModel.resendPasswordResetOtp("reset-uuid-1111-2222-3333")
        while (viewModel.busy) delay(10)

        assertEquals(1, fakeApi.resendPasswordResetCalls)
        assertEquals("reset-uuid-1111-2222-3333", fakeApi.lastResendPasswordReset?.resetId)
        assertNotNull(viewModel.pwdResetResendState)
        assertEquals(300L, viewModel.pwdResetResendState?.expiresInSeconds)
        assertEquals(60L, viewModel.pwdResetResendState?.cooldownSeconds)
        assertFalse(viewModel.pwdResetExpired)
        assertNull(viewModel.pwdResetRemainingAttempts)
    }

    @Test
    fun confirmPasswordReset_ClientValidation_ShortPasswordRejected() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi()
        val repo = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        viewModel.confirmPasswordReset(
            resetId = "reset-uuid-1111-2222-3333",
            resetToken = "jwt-reset-token-xyz-123",
            newPassword = "short",
            confirmation = "short",
            email = "user@example.com"
        )
        while (viewModel.busy) delay(10)

        assertEquals(0, fakeApi.confirmPasswordResetCalls)
        assertNull(viewModel.pwdResetSuccessState)
        assertEquals("Mật khẩu cần ít nhất 8 ký tự.", viewModel.message)
    }

    @Test
    fun confirmPasswordReset_ClientValidation_PasswordMismatchRejected() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi()
        val repo = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        viewModel.confirmPasswordReset(
            resetId = "reset-uuid-1111-2222-3333",
            resetToken = "jwt-reset-token-xyz-123",
            newPassword = "password123",
            confirmation = "differentPassword",
            email = "user@example.com"
        )
        while (viewModel.busy) delay(10)

        assertEquals(0, fakeApi.confirmPasswordResetCalls)
        assertNull(viewModel.pwdResetSuccessState)
        assertEquals("Mật khẩu xác nhận không khớp.", viewModel.message)
    }

    @Test
    fun confirmPasswordReset_Success_SetsPwdResetSuccessStateAndNoAutoLogin() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi()
        val repo = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        viewModel.confirmPasswordReset(
            resetId = "reset-uuid-1111-2222-3333",
            resetToken = "jwt-reset-token-xyz-123",
            newPassword = "ValidPassword123!",
            confirmation = "ValidPassword123!",
            email = "user@example.com"
        )
        while (viewModel.busy) delay(10)

        assertEquals(1, fakeApi.confirmPasswordResetCalls)
        assertEquals("reset-uuid-1111-2222-3333", fakeApi.lastConfirmPasswordReset?.resetId)
        assertEquals("jwt-reset-token-xyz-123", fakeApi.lastConfirmPasswordReset?.resetToken)
        assertEquals("ValidPassword123!", fakeApi.lastConfirmPasswordReset?.newPassword)
        assertNotNull(viewModel.pwdResetSuccessState)
        assertEquals("user@example.com", viewModel.pwdResetSuccessState?.email)
        assertNull("User must NOT be auto-logged in after reset", AuthSessionStore.currentUser)
        assertNull("Snapshot must be null after reset", AuthSessionStore.snapshotOrNull())
    }

    @Test
    fun confirmPasswordReset_WhenActiveSessionExists_DoesNotPolluteSession() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi()
        val repo = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repo, Dispatchers.Unconfined)

        AuthSessionStore.save(
            accessToken = "existing-access-token",
            userId = "999",
            expiresInSeconds = 1800,
            fullName = "Existing User",
            email = "existing@example.com"
        )
        assertEquals("999", AuthSessionStore.currentUser?.userId)

        viewModel.confirmPasswordReset(
            resetId = "reset-uuid-1111-2222-3333",
            resetToken = "jwt-reset-token-xyz-123",
            newPassword = "ValidPassword123!",
            confirmation = "ValidPassword123!",
            email = "user@example.com"
        )
        while (viewModel.busy) delay(10)

        assertEquals("999", AuthSessionStore.currentUser?.userId)
        assertEquals("existing-access-token", AuthSessionStore.snapshotOrNull()?.accessToken)
        assertNotNull(viewModel.pwdResetSuccessState)
    }

    @Test
    fun resendPasswordReset_429WithCooldownMessage_ReturnsCooldownActive() = runBlocking {
        val fakeApi = FakePasswordResetAuthApi().apply {
            resendPasswordResetHandler = {
                Response.error(
                    429,
                    """{"status":429,"error":"Too Many Requests","message":"Vui lòng đợi 35 giây trước khi yêu cầu gửi lại mã."}"""
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val repo = RetrofitAuthRepository(fakeApi)
        val result = repo.resendPasswordResetOtp("reset-uuid-1111-2222-3333")

        assertTrue(result is PasswordResetResendResult.CooldownActive)
        val cooldown = result as PasswordResetResendResult.CooldownActive
        assertEquals(35L, cooldown.cooldownSeconds)
        assertTrue(cooldown.message.contains("35 giây"))
    }

    @Test
    fun apiClient_EmailDeliveryEndpointsUseExtendedReadTimeoutAndNoAutoRetry() {
        assertFalse(ApiClient.httpClient.retryOnConnectionFailure)
        assertEquals(20_000, ApiClient.httpClient.readTimeoutMillis)

        val emailPaths = listOf(
            "/api/auth/register/request",
            "/api/auth/register/resend",
            "/api/auth/password-reset/request",
            "/api/auth/password-reset/resend",
            "/api/auth/password-reset/confirm"
        )
        for (path in emailPaths) {
            assertEquals(70, ApiClient.readTimeoutSecondsForPath(path))
            var observedTimeoutMs = -1
            val testClient = ApiClient.httpClient.newBuilder()
                .addInterceptor { chain ->
                    observedTimeoutMs = chain.readTimeoutMillis()
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()

            testClient.newCall(
                Request.Builder().url("http://127.0.0.1:8081$path").build()
            ).execute().close()

            assertEquals("Expected extended readTimeout for $path", 70_000, observedTimeoutMs)
        }

        var loginObservedTimeoutMs = -1
        val loginClient = ApiClient.httpClient.newBuilder()
            .addInterceptor { chain ->
                loginObservedTimeoutMs = chain.readTimeoutMillis()
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        loginClient.newCall(
            Request.Builder().url("http://127.0.0.1:8081/api/auth/login").build()
        ).execute().close()
        assertEquals(20_000, loginObservedTimeoutMs)
    }

    @Test
    fun requestPasswordReset_SocketTimeout_DoesNotAutoRetryAndReportsTimeoutMessage() = runBlocking {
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

            val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined)
            viewModel.requestPasswordReset("user@example.com")
            while (viewModel.busy) delay(10)

            assertEquals(1, attempts)
            assertNull(viewModel.pwdResetPendingState)
            assertNotNull(viewModel.message)
            assertTrue(viewModel.message?.contains("Hết thời gian chờ") == true)
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun confirmPasswordReset_SocketTimeout_DoesNotAutoRetryAndReportsTimeoutMessage() = runBlocking {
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

            val viewModel = AuthViewModel(RetrofitAuthRepository(api), Dispatchers.Unconfined)
            viewModel.confirmPasswordReset(
                resetId = "reset-uuid-1111-2222-3333",
                resetToken = "jwt-reset-token-xyz-123",
                newPassword = "ValidPassword123!",
                confirmation = "ValidPassword123!",
                email = "user@example.com"
            )
            while (viewModel.busy) delay(10)

            assertEquals(1, attempts)
            assertNull(viewModel.pwdResetSuccessState)
            assertNotNull(viewModel.message)
            assertTrue(viewModel.message?.contains("Hết thời gian chờ") == true)
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun apiClient_EmulatorDebugFallbackSwitchesTo10_0_2_2OnConnectExceptionOnly() {
        val observedHosts = mutableListOf<String>()
        val emulatorClient = ApiClient.buildHttpClient(isDebug = true, isEmulator = true)
            .newBuilder()
            .addInterceptor { chain ->
                val host = chain.request().url.host
                observedHosts += host
                if (host == "127.0.0.1") {
                    throw ConnectException("Failed to connect to /127.0.0.1:8081")
                }
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        try {
            emulatorClient.newCall(
                Request.Builder().url("http://127.0.0.1:8081/api/auth/password-reset/request").build()
            ).execute().close()
            emulatorClient.newCall(
                Request.Builder().url("http://127.0.0.1:8081/api/auth/login").build()
            ).execute().close()

            // Call 1: 127.0.0.1 ConnectException -> immediate fallback to 10.0.2.2; Call 2: straight to 10.0.2.2
            assertEquals(listOf("127.0.0.1", "10.0.2.2", "10.0.2.2"), observedHosts)
        } finally {
            emulatorClient.connectionPool.evictAll()
            emulatorClient.dispatcher.executorService.shutdown()
        }

        // SocketTimeoutException must never retry on 10.0.2.2
        val timeoutHosts = mutableListOf<String>()
        val timeoutClient = ApiClient.buildHttpClient(isDebug = true, isEmulator = true)
            .newBuilder()
            .addInterceptor { chain ->
                timeoutHosts += chain.request().url.host
                throw SocketTimeoutException("Read timed out")
            }
            .build()
        try {
            assertThrows(SocketTimeoutException::class.java) {
                timeoutClient.newCall(
                    Request.Builder().url("http://127.0.0.1:8081/api/auth/password-reset/request").build()
                ).execute()
            }
            assertEquals(listOf("127.0.0.1"), timeoutHosts)
        } finally {
            timeoutClient.connectionPool.evictAll()
            timeoutClient.dispatcher.executorService.shutdown()
        }

        // Physical device (isEmulator=false) and Release (isDebug=false) must never rewrite 127.0.0.1
        for (pair in listOf(true to false, false to true)) {
            val hosts = mutableListOf<String>()
            val nonFallbackClient = ApiClient.buildHttpClient(isDebug = pair.first, isEmulator = pair.second)
                .newBuilder()
                .addInterceptor { chain ->
                    hosts += chain.request().url.host
                    throw ConnectException("Connection refused")
                }
                .build()
            try {
                assertThrows(ConnectException::class.java) {
                    nonFallbackClient.newCall(
                        Request.Builder().url("http://127.0.0.1:8081/api/auth/login").build()
                    ).execute()
                }
                assertEquals(listOf("127.0.0.1"), hosts)
            } finally {
                nonFallbackClient.connectionPool.evictAll()
                nonFallbackClient.dispatcher.executorService.shutdown()
            }
        }
    }
}
