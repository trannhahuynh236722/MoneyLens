package com.moneylens.app

import com.moneylens.app.data.auth.AuthResult
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.auth.RetrofitAuthRepository
import com.moneylens.app.data.auth.UnconfiguredAuthRepository
import com.moneylens.app.data.remote.auth.AuthApi
import com.moneylens.app.data.remote.auth.GoogleLoginRequestDto
import com.moneylens.app.data.remote.auth.LoginRequestDto
import com.moneylens.app.data.remote.auth.LoginResponseDto
import com.moneylens.app.data.remote.auth.LogoutRequestDto
import com.moneylens.app.data.remote.auth.OtpRegisterRequestDto
import com.moneylens.app.data.remote.auth.OtpRegisterResponseDto
import com.moneylens.app.data.remote.auth.OtpResendRequestDto
import com.moneylens.app.data.remote.auth.OtpResendResponseDto
import com.moneylens.app.data.remote.auth.OtpVerifyRequestDto
import com.moneylens.app.data.remote.auth.OtpVerifyResponseDto
import com.moneylens.app.data.remote.auth.PasswordResetConfirmRequestDto
import com.moneylens.app.data.remote.auth.PasswordResetConfirmResponseDto
import com.moneylens.app.data.remote.auth.PasswordResetRequestDto
import com.moneylens.app.data.remote.auth.PasswordResetRequestResponseDto
import com.moneylens.app.data.remote.auth.PasswordResetResendRequestDto
import com.moneylens.app.data.remote.auth.PasswordResetResendResponseDto
import com.moneylens.app.data.remote.auth.PasswordResetVerifyRequestDto
import com.moneylens.app.data.remote.auth.PasswordResetVerifyResponseDto
import com.moneylens.app.data.remote.auth.RegisterRequestDto
import com.moneylens.app.data.remote.auth.RegisterResponseDto
import com.moneylens.app.ui.screens.auth.AuthViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import java.io.IOException

class AuthGoogleSignInTest {

    @Before
    fun setUp() {
        AuthSessionStore.clear()
    }

    @After
    fun tearDown() {
        AuthSessionStore.clear()
    }

    open class FakeGoogleAuthApi : AuthApi {
        var googleLoginCalls = 0
        var lastGoogleRequest: GoogleLoginRequestDto? = null

        var googleLoginHandler: suspend (GoogleLoginRequestDto) -> Response<LoginResponseDto> = {
            Response.success(
                LoginResponseDto(
                    userId = 205L,
                    fullName = "Google QA User",
                    email = "google.qa@example.com",
                    accessToken = "qa-google-jwt-token",
                    tokenType = "Bearer",
                    expiresIn = 1800L
                )
            )
        }

        override suspend fun loginWithGoogle(request: GoogleLoginRequestDto): Response<LoginResponseDto> {
            googleLoginCalls++
            lastGoogleRequest = request
            return googleLoginHandler(request)
        }

        override suspend fun login(request: LoginRequestDto): Response<LoginResponseDto> = throw UnsupportedOperationException()
        override suspend fun register(request: RegisterRequestDto): Response<RegisterResponseDto> = throw UnsupportedOperationException()
        override suspend fun refresh(request: com.moneylens.app.data.remote.auth.RefreshRequestDto): Response<com.moneylens.app.data.remote.auth.RefreshResponseDto> = throw UnsupportedOperationException()
        override suspend fun logout(request: LogoutRequestDto): Response<Unit> = throw UnsupportedOperationException()
        override suspend fun requestRegistrationOtp(request: OtpRegisterRequestDto): Response<OtpRegisterResponseDto> = throw UnsupportedOperationException()
        override suspend fun verifyRegistrationOtp(request: OtpVerifyRequestDto): Response<OtpVerifyResponseDto> = throw UnsupportedOperationException()
        override suspend fun resendRegistrationOtp(request: OtpResendRequestDto): Response<OtpResendResponseDto> = throw UnsupportedOperationException()
        override suspend fun requestPasswordReset(request: PasswordResetRequestDto): Response<PasswordResetRequestResponseDto> = throw UnsupportedOperationException()
        override suspend fun verifyPasswordReset(request: PasswordResetVerifyRequestDto): Response<PasswordResetVerifyResponseDto> = throw UnsupportedOperationException()
        override suspend fun resendPasswordReset(request: PasswordResetResendRequestDto): Response<PasswordResetResendResponseDto> = throw UnsupportedOperationException()
        override suspend fun confirmPasswordReset(request: PasswordResetConfirmRequestDto): Response<PasswordResetConfirmResponseDto> = throw UnsupportedOperationException()
    }

    @Test
    fun loginWithGoogle_Success_SavesSessionAndAuthenticates() = runBlocking {
        val fakeApi = FakeGoogleAuthApi()
        val repository = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repository, Dispatchers.Unconfined)

        viewModel.loginWithGoogle("valid-sample-id-token")

        assertTrue(viewModel.authenticated)
        assertNull(viewModel.message)
        assertFalse(viewModel.busy)
        assertEquals(1, fakeApi.googleLoginCalls)
        assertEquals("valid-sample-id-token", fakeApi.lastGoogleRequest?.idToken)

        val currentUser = AuthSessionStore.currentUser
        assertNotNull(currentUser)
        assertEquals("205", currentUser?.userId)
        assertEquals("Google QA User", currentUser?.fullName)
        assertEquals("google.qa@example.com", currentUser?.email)
    }

    @Test
    fun loginWithGoogle_LocalEmailCollision_Returns409ConflictMessage() = runBlocking {
        val fakeApi = FakeGoogleAuthApi().apply {
            googleLoginHandler = {
                Response.error(
                    409,
                    "{\"status\":409,\"message\":\"Email nay da duoc dang ky bang mat khau.\"}"
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val repository = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repository, Dispatchers.Unconfined)

        viewModel.loginWithGoogle("colliding-id-token")

        assertFalse(viewModel.authenticated)
        assertNull(AuthSessionStore.currentUser)
        assertEquals(
            "Email này đã được đăng ký bằng mật khẩu. Vui lòng đăng nhập bằng mật khẩu.",
            viewModel.message
        )
    }

    @Test
    fun loginWithGoogle_InvalidToken_Returns401Message() = runBlocking {
        val fakeApi = FakeGoogleAuthApi().apply {
            googleLoginHandler = {
                Response.error(
                    401,
                    "{\"status\":401,\"message\":\"Google ID Token khong hop le\"}"
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val repository = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repository, Dispatchers.Unconfined)

        viewModel.loginWithGoogle("invalid-token")

        assertFalse(viewModel.authenticated)
        assertEquals(
            "Đăng nhập Google không thành công. Token không hợp lệ hoặc đã hết hạn.",
            viewModel.message
        )
    }

    @Test
    fun loginWithGoogle_AccountLocked_Returns403Message() = runBlocking {
        val fakeApi = FakeGoogleAuthApi().apply {
            googleLoginHandler = {
                Response.error(
                    403,
                    "{\"status\":403,\"message\":\"Tai khoan da bi khoa\"}"
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val repository = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repository, Dispatchers.Unconfined)

        viewModel.loginWithGoogle("locked-account-token")

        assertFalse(viewModel.authenticated)
        assertEquals(
            "Tài khoản của bạn đã bị khóa hoặc ngừng hoạt động.",
            viewModel.message
        )
    }

    @Test
    fun loginWithGoogle_ServiceDisabled_Returns503Message() = runBlocking {
        val fakeApi = FakeGoogleAuthApi().apply {
            googleLoginHandler = {
                Response.error(
                    503,
                    "{\"status\":503,\"message\":\"Google Sign-In disabled\"}"
                        .toResponseBody("application/json".toMediaType())
                )
            }
        }
        val repository = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repository, Dispatchers.Unconfined)

        viewModel.loginWithGoogle("any-token")

        assertFalse(viewModel.authenticated)
        assertEquals(
            "Đăng nhập Google hiện chưa được kích hoạt trên máy chủ.",
            viewModel.message
        )
    }

    @Test
    fun loginWithGoogle_BlankToken_ReturnsValidationErrorWithoutCallingApi() = runBlocking {
        val fakeApi = FakeGoogleAuthApi()
        val repository = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repository, Dispatchers.Unconfined)

        viewModel.loginWithGoogle("   ")

        assertFalse(viewModel.authenticated)
        assertEquals(0, fakeApi.googleLoginCalls)
        assertEquals("Google ID Token không hợp lệ.", viewModel.message)
    }

    @Test
    fun loginWithGoogle_NetworkError_ReturnsNetworkErrorMessage() = runBlocking {
        val fakeApi = FakeGoogleAuthApi().apply {
            googleLoginHandler = { throw IOException("Connection reset") }
        }
        val repository = RetrofitAuthRepository(fakeApi)
        val viewModel = AuthViewModel(repository, Dispatchers.Unconfined)

        viewModel.loginWithGoogle("valid-token")

        assertFalse(viewModel.authenticated)
        assertEquals(
            "Không thể kết nối máy chủ. Kiểm tra mạng và Backend.",
            viewModel.message
        )
    }

    @Test
    fun social_GoogleWithLauncher_InvokesLauncher() {
        val viewModel = AuthViewModel(UnconfiguredAuthRepository())
        var launched = false
        viewModel.onLaunchGoogleSignIn = { launched = true }

        viewModel.social("Google")

        assertTrue(launched)
        assertNull(viewModel.message)
    }

    @Test
    fun social_GoogleWithoutLauncher_ShowsConfigurationMessage() {
        val viewModel = AuthViewModel(UnconfiguredAuthRepository())
        viewModel.onLaunchGoogleSignIn = null

        viewModel.social("Google")

        assertEquals("Đăng nhập Google chưa được cấu hình Client ID.", viewModel.message)
    }

    @Test
    fun unconfiguredRepository_loginWithGoogle_ReturnsFailure() = runBlocking {
        val repo = UnconfiguredAuthRepository()
        val result = repo.loginWithGoogle("any-token")
        assertTrue(result is AuthResult.Failure)
        assertEquals("Đăng nhập Google chưa được kết nối máy chủ.", (result as AuthResult.Failure).message)
    }

    @Test
    fun launchGoogleSignIn_WhenUnconfigured_SetsConfigMessage() {
        val viewModel = AuthViewModel(UnconfiguredAuthRepository())
        com.moneylens.app.data.auth.AuthConfiguration.setGoogleClientIdForTesting("")
        try {
            val fakeContext = android.content.ContextWrapper(null)

            viewModel.launchGoogleSignIn(fakeContext)

            assertFalse(viewModel.authenticated)
            assertEquals("Đăng nhập Google chưa được cấu hình Client ID.", viewModel.message)
        } finally {
            com.moneylens.app.data.auth.AuthConfiguration.resetForTesting()
        }
    }
}


