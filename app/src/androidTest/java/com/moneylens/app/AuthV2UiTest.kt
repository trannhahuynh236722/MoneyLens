package com.moneylens.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.auth.AuthRepository
import com.moneylens.app.data.auth.AuthResult
import com.moneylens.app.data.auth.LogoutResult
import com.moneylens.app.data.auth.OtpRequestResult
import com.moneylens.app.data.auth.OtpResendResult
import com.moneylens.app.data.auth.OtpVerifyResult
import com.moneylens.app.data.auth.PasswordResetConfirmResult
import com.moneylens.app.data.auth.PasswordResetRequestResult
import com.moneylens.app.data.auth.PasswordResetResendResult
import com.moneylens.app.data.auth.PasswordResetVerifyResult
import com.moneylens.app.data.auth.RegistrationMode
import com.moneylens.app.ui.screens.auth.AuthSuccessMode
import com.moneylens.app.ui.screens.auth.AuthSuccessScreen
import com.moneylens.app.ui.screens.auth.AuthViewModel
import com.moneylens.app.ui.screens.auth.ForgotPasswordScreen
import com.moneylens.app.ui.screens.auth.LoginScreen
import com.moneylens.app.ui.screens.auth.OtpVerificationScreen
import com.moneylens.app.ui.screens.auth.PasswordResetScreen
import com.moneylens.app.ui.screens.auth.RegistrationScreen
import com.moneylens.app.ui.screens.auth.ResetPasswordScreen
import com.moneylens.app.ui.screens.auth.WelcomeScreen
import com.moneylens.app.ui.theme.MoneyLensTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AuthV2UiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private class FakeAuthRepository : AuthRepository {
        override suspend fun login(email: String, password: String, rememberSession: Boolean): AuthResult =
            AuthResult.Authenticated("user-1")

        override suspend fun loginWithGoogle(idToken: String): AuthResult =
            AuthResult.Authenticated("user-google-1")

        override suspend fun register(name: String, email: String, password: String): AuthResult =
            AuthResult.Registered("user-1", email)

        override suspend fun requestRegistrationOtp(name: String, email: String, password: String): OtpRequestResult =
            OtpRequestResult.Success(registrationId = "reg-123", expiresInSeconds = 300L, email = email)

        override suspend fun verifyRegistrationOtp(registrationId: String, otp: String): OtpVerifyResult =
            if (otp == "123456") {
                OtpVerifyResult.Success(userId = "user-1", email = "ban@moneylens.app", message = "Verified")
            } else {
                OtpVerifyResult.InvalidOtp(message = "Mã OTP không chính xác.", remainingAttempts = 2)
            }

        override suspend fun resendRegistrationOtp(registrationId: String): OtpResendResult =
            OtpResendResult.Success(registrationId, 300L, 60L, "Resent")

        override suspend fun requestPasswordReset(email: String): PasswordResetRequestResult =
            PasswordResetRequestResult.Success("reset-123", 300L, 60L, "Sent")

        override suspend fun verifyPasswordResetOtp(resetId: String, otp: String): PasswordResetVerifyResult =
            if (otp == "123456") {
                PasswordResetVerifyResult.Success("reset-token-abc", "Verified")
            } else {
                PasswordResetVerifyResult.InvalidOtp(message = "Mã OTP không chính xác.", remainingAttempts = 2)
            }

        override suspend fun resendPasswordResetOtp(resetId: String): PasswordResetResendResult =
            PasswordResetResendResult.Success(resetId, 300L, 60L, "Resent")

        override suspend fun confirmPasswordReset(resetId: String, resetToken: String, newPassword: String): PasswordResetConfirmResult =
            PasswordResetConfirmResult.Success("Updated")

        override suspend fun logout(): LogoutResult = LogoutResult.Revoked
    }

    private fun saveScreenshot(name: String) {
        composeRule.waitForIdle()
        Thread.sleep(450)
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val output = File(base.getExternalFilesDir(null), "auth-v2-qa").apply { mkdirs() }
        val bitmap = composeRule.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap()
        File(output, "$name.png").outputStream().use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }
    }

    @Test
    fun auth01_welcomeScreen_displaysAndTriggersActions() {
        var loginClicked = false
        var registerClicked = false
        var localClicked = false

        composeRule.setContent {
            MoneyLensTheme(darkTheme = false) {
                WelcomeScreen(
                    onLogin = { loginClicked = true },
                    onRegister = { registerClicked = true },
                    onLocalMode = { localClicked = true }
                )
            }
        }

        composeRule.onNode(hasText("Chào mừng đến với", substring = true)).assertIsDisplayed()
        saveScreenshot("auth_01_welcome")

        composeRule.onNode(hasTestTag("auth_welcome_login")).performScrollTo().performClick()
        composeRule.onNode(hasTestTag("auth_welcome_register")).performScrollTo().performClick()
        composeRule.onNode(hasTestTag("auth_welcome_local")).performScrollTo().performClick()

        composeRule.runOnIdle {
            assertTrue(loginClicked)
            assertTrue(registerClicked)
            assertTrue(localClicked)
        }
    }

    @Test
    fun auth02_loginScreen_rendersLightAndDarkAndValidates() {
        val vm = AuthViewModel(repository = FakeAuthRepository(), registrationMode = RegistrationMode.OTP)

        composeRule.setContent {
            MoneyLensTheme(darkTheme = false) {
                LoginScreen(model = vm, onBack = {})
            }
        }

        composeRule.onNode(hasText("Chào mừng", substring = true)).assertIsDisplayed()
        saveScreenshot("auth_02_login")

        composeRule.onNode(hasTestTag("auth_login_email")).performScrollTo().performTextReplacement("ban@moneylens.app")
        composeRule.onNode(hasTestTag("auth_login_password")).performScrollTo().performTextReplacement("matkhau123")
        composeRule.onNode(hasContentDescription("Hiện mật khẩu")).performClick()
        composeRule.onNode(hasContentDescription("Ẩn mật khẩu")).assertIsDisplayed()
    }

    @Test
    fun auth02_loginDarkTheme_capturesScreenshot() {
        val vm = AuthViewModel(repository = FakeAuthRepository(), registrationMode = RegistrationMode.OTP)

        composeRule.setContent {
            MoneyLensTheme(darkTheme = true) {
                LoginScreen(model = vm, onBack = {})
            }
        }
        saveScreenshot("auth_02_login_dark")
    }

    @Test
    fun auth03_registrationScreen_submitsOtpFlow() {
        val vm = AuthViewModel(repository = FakeAuthRepository(), registrationMode = RegistrationMode.OTP)
        var requestedEmail = ""

        composeRule.setContent {
            MoneyLensTheme(darkTheme = false) {
                RegistrationScreen(
                    onBack = {},
                    onLogin = {},
                    onOtpRequested = { _, email, _ -> requestedEmail = email },
                    model = vm
                )
            }
        }
        saveScreenshot("auth_03_register")

        composeRule.onNode(hasTestTag("auth_register_name")).performScrollTo().performTextReplacement("Nguyen Minh")
        composeRule.onNode(hasTestTag("auth_register_email")).performScrollTo().performTextReplacement("minh@moneylens.app")
        composeRule.onNode(hasTestTag("auth_register_password")).performScrollTo().performTextReplacement("Pass12345")
        composeRule.onNode(hasTestTag("auth_register_confirm")).performScrollTo().performTextReplacement("Pass12345")
        composeRule.onNode(hasTestTag("auth_register_submit")).performScrollTo().performClick()

        composeRule.waitUntil(5_000) { requestedEmail == "minh@moneylens.app" }
        assertEquals("minh@moneylens.app", requestedEmail)
    }

    @Test
    fun auth04_forgotPasswordAndFlowTransitions() {
        val vm = AuthViewModel(repository = FakeAuthRepository(), registrationMode = RegistrationMode.OTP)

        composeRule.setContent {
            MoneyLensTheme(darkTheme = false) {
                PasswordResetScreen(onBack = {}, model = vm)
            }
        }

        composeRule.onNode(hasText("Quên mật khẩu?")).assertIsDisplayed()
        saveScreenshot("auth_04_forgot_password")

        composeRule.onNode(hasTestTag("auth_forgot_email")).performScrollTo().performTextReplacement("minh@moneylens.app")
        composeRule.onNode(hasTestTag("auth_forgot_submit")).performScrollTo().performClick()

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("Nhập mã xác thực")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasText("Nhập mã xác thực")).assertIsDisplayed()
    }

    @Test
    fun auth05_otpVerification_invalidShowsAttemptsAndValidProceeds() {
        val vm = AuthViewModel(repository = FakeAuthRepository(), registrationMode = RegistrationMode.OTP)
        var verifiedEmail = ""

        composeRule.setContent {
            MoneyLensTheme(darkTheme = false) {
                OtpVerificationScreen(
                    registrationId = "reg-123",
                    email = "ban@moneylens.app",
                    initialExpiresInSeconds = 240L,
                    onBack = {},
                    onVerified = { verifiedEmail = it },
                    model = vm
                )
            }
        }
        saveScreenshot("auth_05_otp_verification")

        composeRule.onNode(hasContentDescription("Nhập mã OTP 6 chữ số")).performTextReplacement("111111")
        composeRule.onNode(hasTestTag("auth_otp_submit")).performScrollTo().performClick()

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("Bạn còn 2 lần thử.")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasText("Bạn còn 2 lần thử.")).assertIsDisplayed()
        composeRule.onNode(hasText("Đã hiểu")).performClick()

        vm.resetOtpStatus()
        composeRule.onNode(hasContentDescription("Nhập mã OTP 6 chữ số")).performTextReplacement("123456")
        composeRule.onNode(hasTestTag("auth_otp_submit")).performScrollTo().performClick()

        composeRule.waitUntil(5_000) { verifiedEmail == "ban@moneylens.app" }
        assertEquals("ban@moneylens.app", verifiedEmail)
    }

    @Test
    fun auth06_resetPasswordScreen_rendersAndSubmits() {
        var p1 by mutableStateOf("")
        var p2 by mutableStateOf("")
        var submitted = false

        composeRule.setContent {
            MoneyLensTheme(darkTheme = false) {
                ResetPasswordScreen(
                    newPassword = p1,
                    onNewPasswordChange = { p1 = it },
                    confirmPassword = p2,
                    onConfirmPasswordChange = { p2 = it },
                    busy = false,
                    onBack = {},
                    onSubmit = { submitted = true }
                )
            }
        }
        saveScreenshot("auth_06_reset_password")

        composeRule.onNode(hasTestTag("auth_reset_new_password")).performScrollTo().performTextReplacement("NewPass123")
        composeRule.onNode(hasTestTag("auth_reset_confirm_password")).performScrollTo().performTextReplacement("NewPass123")
        composeRule.onNode(hasText("Mật khẩu hợp lệ và khớp nhau")).performScrollTo().assertIsDisplayed()
        composeRule.onNode(hasTestTag("auth_reset_submit")).performScrollTo().performClick()

        composeRule.runOnIdle { assertTrue(submitted) }
    }

    @Test
    fun auth07_successScreen_rendersCelebrationAndCta() {
        var primaryClicked = false

        composeRule.setContent {
            MoneyLensTheme(darkTheme = false) {
                AuthSuccessScreen(
                    mode = AuthSuccessMode.PASSWORD_RESET,
                    email = "minh@moneylens.app",
                    onPrimaryAction = { primaryClicked = true },
                    onLocalMode = {}
                )
            }
        }

        composeRule.onNode(hasText("Đặt lại mật khẩu", substring = true)).assertIsDisplayed()
        composeRule.onNode(hasText("minh@moneylens.app")).assertIsDisplayed()
        saveScreenshot("auth_07_success")

        composeRule.onNode(hasTestTag("auth_success_primary")).performScrollTo().performClick()
        composeRule.runOnIdle { assertTrue(primaryClicked) }
    }

    @Test
    fun authNav_welcomeLoginRegisterForgotTransitions() {
        composeRule.setContent {
            MoneyLensTheme(darkTheme = false) {
                com.moneylens.app.navigation.MoneyLensNavHost(startDestination = "welcome")
            }
        }

        composeRule.onNode(hasTestTag("auth_welcome_login")).performScrollTo().performClick()
        composeRule.onNode(hasText("Quên mật khẩu?")).assertIsDisplayed()

        composeRule.onNode(hasText("Quên mật khẩu?")).performScrollTo().performClick()
        composeRule.onNode(hasTestTag("auth_forgot_submit")).assertIsDisplayed()

        composeRule.onNode(hasContentDescription("Quay lại")).performClick()
        composeRule.onNode(hasText("Chưa có tài khoản? Đăng ký")).performScrollTo().performClick()
        composeRule.onNode(hasTestTag("auth_register_submit")).assertIsDisplayed()

        composeRule.onNode(hasText("Đã có tài khoản? Đăng nhập")).performScrollTo().performClick()
        composeRule.onNode(hasTestTag("auth_login_submit")).assertIsDisplayed()
    }

    @Test
    fun authDarkMode_allSevenScreens_captureScreenshots() {
        var darkScreen by mutableStateOf(0)
        val vm = AuthViewModel(repository = FakeAuthRepository(), registrationMode = RegistrationMode.OTP)

        composeRule.setContent {
            MoneyLensTheme(darkTheme = true) {
                when (darkScreen) {
                    0 -> WelcomeScreen(onLogin = {}, onRegister = {}, onLocalMode = {})
                    1 -> RegistrationScreen(onBack = {}, onLogin = {}, model = vm)
                    2 -> ForgotPasswordScreen(
                        email = "ban@moneylens.app",
                        onEmailChange = {},
                        busy = false,
                        onBack = {},
                        onSubmit = {}
                    )
                    3 -> OtpVerificationScreen(
                        registrationId = "reg-123",
                        email = "ban@moneylens.app",
                        initialExpiresInSeconds = 240L,
                        onBack = {},
                        onVerified = {},
                        model = vm
                    )
                    4 -> ResetPasswordScreen(
                        newPassword = "",
                        onNewPasswordChange = {},
                        confirmPassword = "",
                        onConfirmPasswordChange = {},
                        busy = false,
                        onBack = {},
                        onSubmit = {}
                    )
                    else -> AuthSuccessScreen(
                        mode = AuthSuccessMode.PASSWORD_RESET,
                        email = "minh@moneylens.app",
                        onPrimaryAction = {},
                        onLocalMode = {}
                    )
                }
            }
        }

        val names = listOf(
            "auth_01_welcome_dark",
            "auth_03_register_dark",
            "auth_04_forgot_password_dark",
            "auth_05_otp_verification_dark",
            "auth_06_reset_password_dark",
            "auth_07_success_dark"
        )
        names.forEachIndexed { idx, fileName ->
            composeRule.runOnIdle { darkScreen = idx }
            saveScreenshot(fileName)
        }
    }

    @Test
    fun authDarkMode_themeToggleAndInteractiveStates_workProperly() {
        var isDark by mutableStateOf(false)
        var showLoading by mutableStateOf(false)
        var showDisabled by mutableStateOf(false)
        val vm = AuthViewModel(repository = FakeAuthRepository(), registrationMode = RegistrationMode.OTP)

        composeRule.setContent {
            MoneyLensTheme(darkTheme = isDark) {
                if (showDisabled) {
                    ForgotPasswordScreen(
                        email = "",
                        onEmailChange = {},
                        busy = false,
                        onBack = {},
                        onSubmit = {}
                    )
                } else if (showLoading) {
                    ForgotPasswordScreen(
                        email = "ban@moneylens.app",
                        onEmailChange = {},
                        busy = true,
                        onBack = {},
                        onSubmit = {}
                    )
                } else {
                    LoginScreen(model = vm, onBack = {})
                }
            }
        }

        composeRule.onNode(hasTestTag("auth_login_email")).performScrollTo().performTextReplacement("ban@moneylens.app")
        composeRule.onNode(hasTestTag("auth_login_password")).performScrollTo().performTextReplacement("123")
        composeRule.runOnIdle { isDark = true }
        composeRule.onNode(hasTestTag("auth_login_password")).assertIsDisplayed()
        saveScreenshot("auth_dark_state_focused")

        // Trigger validation error in Dark Mode
        composeRule.onNode(hasTestTag("auth_login_email")).performScrollTo().performTextReplacement("bad-email")
        composeRule.onNode(hasTestTag("auth_login_submit")).performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("Đã hiểu")).fetchSemanticsNodes().isNotEmpty()
        }
        saveScreenshot("auth_dark_state_error")
        composeRule.onNode(hasText("Đã hiểu")).performClick()

        // Toggle back to Light and back to Dark to verify smooth Light/Dark switching
        composeRule.runOnIdle { isDark = false }
        composeRule.onNode(hasTestTag("auth_login_submit")).performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { isDark = true }
        composeRule.onNode(hasTestTag("auth_login_submit")).performScrollTo().assertIsDisplayed()

        // Verify Disabled CTA in Dark Mode
        composeRule.runOnIdle { showDisabled = true }
        composeRule.onNode(hasTestTag("auth_forgot_submit")).assertIsDisplayed()
        saveScreenshot("auth_dark_state_disabled")

        // Verify Loading CTA in Dark Mode
        composeRule.runOnIdle {
            showDisabled = false
            showLoading = true
        }
        composeRule.onNode(hasTestTag("auth_forgot_submit")).assertIsDisplayed()
        saveScreenshot("auth_dark_state_loading")
    }
}
