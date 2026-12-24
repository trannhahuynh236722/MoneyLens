package com.moneylens.app.ui.screens.auth

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

enum class PasswordResetStep {
    EMAIL,
    OTP,
    NEW_PASSWORD
}

@Composable
fun PasswordResetScreen(
    onBack: () -> Unit,
    onResetSuccess: (email: String) -> Unit = {},
    model: AuthViewModel = viewModel()
) {
    var step by rememberSaveable { mutableStateOf(PasswordResetStep.EMAIL) }
    var email by rememberSaveable { mutableStateOf("") }
    var resetId by rememberSaveable { mutableStateOf("") }

    // OTP và mật khẩu mới tuyệt đối không lưu trong SavedStateHandle để bảo mật
    var otp by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var resetToken by remember { mutableStateOf("") }
    var shakeTrigger by remember { mutableIntStateOf(0) }

    val timerState = rememberOtpDeadlineTimerState(300L)

    // Ticker cập nhật thời gian theo monotonic deadline
    LaunchedEffect(step) {
        if (step == PasswordResetStep.OTP) {
            while (isActive) {
                delay(500L)
                timerState.tick()
            }
        }
    }

    // Chuyển sang bước OTP khi nhận được resetId
    LaunchedEffect(model.pwdResetPendingState) {
        model.pwdResetPendingState?.let { state ->
            resetId = state.resetId
            email = state.email
            otp = ""
            timerState.setDeadlines(state.expiresInSeconds, state.cooldownSeconds)
            step = PasswordResetStep.OTP
            model.consumePwdResetPendingState()
            model.showMessage(
                state.message.ifBlank {
                    "Nếu email tồn tại trong hệ thống, mã xác thực đã được gửi đến hộp thư của bạn."
                }
            )
        }
    }

    // Chuyển sang bước đổi mật khẩu khi OTP được xác thực thành công
    LaunchedEffect(model.pwdResetVerifiedState) {
        model.pwdResetVerifiedState?.let { state ->
            resetToken = state.resetToken
            step = PasswordResetStep.NEW_PASSWORD
            model.consumePwdResetVerifiedState()
            model.showMessage("Xác thực mã OTP thành công. Vui lòng nhập mật khẩu mới.")
        }
    }

    // Cập nhật khi resend OTP thành công
    LaunchedEffect(model.pwdResetResendState) {
        model.pwdResetResendState?.let { state ->
            timerState.setDeadlines(state.expiresInSeconds, state.cooldownSeconds)
            otp = ""
            model.consumePwdResetResendState()
            model.showMessage(state.message.ifBlank { "Mã xác thực mới đã được gửi tới email của bạn." })
        }
    }

    // Khi hoàn tất đổi mật khẩu thành công: điều hướng sang màn hình Success / Login (không tự động đăng nhập)
    LaunchedEffect(model.pwdResetSuccessState) {
        model.pwdResetSuccessState?.let { state ->
            val userEmail = state.email
            model.consumePwdResetSuccessState()
            onResetSuccess(userEmail)
        }
    }

    LaunchedEffect(model.pwdResetRemainingAttempts, model.pwdResetLocked, model.pwdResetExpired) {
        if (model.pwdResetRemainingAttempts != null || model.pwdResetLocked || model.pwdResetExpired) {
            shakeTrigger++
        }
    }

    val remainingSeconds = timerState.remainingSeconds
    val cooldownSeconds = timerState.cooldownSeconds
    val isExpired = remainingSeconds <= 0L || model.pwdResetExpired || timerState.isUncertain
    val isLocked = model.pwdResetLocked

    AnimatedContent(
        targetState = step,
        transitionSpec = {
            val forward = targetState.ordinal >= initialState.ordinal
            (slideInHorizontally(tween(260)) { if (forward) it / 4 else -it / 4 } + fadeIn(tween(240))) togetherWith
                (slideOutHorizontally(tween(200)) { if (forward) -it / 6 else it / 6 } + fadeOut(tween(180)))
        },
        label = "password_reset_step_transition"
    ) { currentStep ->
        when (currentStep) {
            PasswordResetStep.EMAIL -> {
                ForgotPasswordScreen(
                    email = email,
                    onEmailChange = { email = it },
                    busy = model.busy,
                    onBack = onBack,
                    onSubmit = { model.requestPasswordReset(email) }
                )
            }

            PasswordResetStep.OTP -> {
                OtpVerificationContent(
                    title = "Nhập mã xác thực",
                    email = email,
                    otp = otp,
                    onOtpChange = { input ->
                        val digitsOnly = input.filter { it.isDigit() }
                        if (digitsOnly.length <= 6 && !model.busy && !isExpired && !isLocked) {
                            otp = digitsOnly
                        }
                    },
                    remainingSeconds = remainingSeconds,
                    cooldownSeconds = cooldownSeconds,
                    isUncertainTimer = timerState.isUncertain,
                    isExpired = isExpired,
                    isLocked = isLocked,
                    remainingAttempts = model.pwdResetRemainingAttempts,
                    busy = model.busy,
                    canSubmit = otp.length == 6 && !model.busy && !isExpired && !isLocked,
                    shakeTrigger = shakeTrigger,
                    expiredRecoveryLabel = "Gửi lại yêu cầu mới",
                    resendActiveLabel = "Chưa nhận được mã? Gửi lại",
                    lockedMessage = "Yêu cầu đã bị khóa do nhập sai quá số lần quy định.",
                    expiredMessage = "Mã xác thực đã hết hạn. Vui lòng gửi lại yêu cầu mới.",
                    onBack = {
                        step = PasswordResetStep.EMAIL
                        otp = ""
                    },
                    onSubmit = { model.verifyPasswordResetOtp(resetId, otp) },
                    onResend = { model.resendPasswordResetOtp(resetId) },
                    onExpiredRecovery = {
                        otp = ""
                        model.resetPwdResetStatus()
                        step = PasswordResetStep.EMAIL
                    }
                )
            }

            PasswordResetStep.NEW_PASSWORD -> {
                ResetPasswordScreen(
                    newPassword = newPassword,
                    onNewPasswordChange = { newPassword = it },
                    confirmPassword = confirmPassword,
                    onConfirmPasswordChange = { confirmPassword = it },
                    busy = model.busy,
                    onBack = {
                        step = PasswordResetStep.EMAIL
                        otp = ""
                        newPassword = ""
                        confirmPassword = ""
                        resetToken = ""
                        model.resetPwdResetStatus()
                    },
                    onSubmit = {
                        model.confirmPasswordReset(
                            resetId = resetId,
                            resetToken = resetToken,
                            newPassword = newPassword,
                            confirmation = confirmPassword,
                            email = email
                        )
                    }
                )
            }
        }
    }

    AuthMessage(model)
}

@Preview(widthDp = 360, heightDp = 800)
@Composable
fun PasswordResetDarkPreview() {
    MoneyLensTheme(darkTheme = true) {
        PasswordResetScreen(onBack = {})
    }
}
