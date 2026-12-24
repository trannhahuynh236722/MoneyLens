package com.moneylens.app.ui.screens.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.R
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

@Composable
fun OtpVerificationScreen(
    registrationId: String,
    email: String,
    initialExpiresInSeconds: Long = 300L,
    onBack: () -> Unit,
    onVerified: (email: String) -> Unit,
    onNavigateToRegister: () -> Unit = onBack,
    model: AuthViewModel = viewModel()
) {
    // OTP thuần tuyệt đối không lưu vào SavedStateHandle để bảo vệ an toàn
    var otp by remember { mutableStateOf("") }
    var shakeTrigger by remember { mutableIntStateOf(0) }
    val timerState = rememberOtpDeadlineTimerState(initialExpiresInSeconds)

    // Ticker cập nhật thời gian theo deadline thực tế và monotonic clock
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(500L)
            timerState.tick()
        }
    }

    // Điều hướng khi xác thực thành công
    LaunchedEffect(model.verifiedUser) {
        model.verifiedUser?.let { user ->
            model.consumeVerifiedUser()
            onVerified(user.email)
        }
    }

    // Cập nhật khi resend thành công
    LaunchedEffect(model.resendSuccessState) {
        model.resendSuccessState?.let { resend ->
            timerState.setDeadlines(resend.expiresInSeconds, resend.cooldownSeconds)
            otp = ""
            model.consumeResendSuccessState()
            model.showMessage(resend.message.ifBlank { "Mã OTP mới đã được gửi tới email của bạn." })
        }
    }

    LaunchedEffect(model.remainingAttempts, model.otpLocked, model.otpExpired) {
        if (model.remainingAttempts != null || model.otpLocked || model.otpExpired) {
            shakeTrigger++
        }
    }

    val remainingSeconds = timerState.remainingSeconds
    val cooldownSeconds = timerState.cooldownSeconds
    val isExpired = remainingSeconds <= 0L || model.otpExpired || timerState.isUncertain
    val isLocked = model.otpLocked
    val canSubmit = otp.length == 6 && !model.busy && !isExpired && !isLocked

    OtpVerificationContent(
        title = "Xác thực tài khoản",
        email = email,
        otp = otp,
        onOtpChange = { otp = it },
        remainingSeconds = remainingSeconds,
        cooldownSeconds = cooldownSeconds,
        isUncertainTimer = timerState.isUncertain,
        isExpired = isExpired,
        isLocked = isLocked,
        remainingAttempts = model.remainingAttempts,
        busy = model.busy,
        canSubmit = canSubmit,
        shakeTrigger = shakeTrigger,
        expiredRecoveryLabel = "Quay lại đăng ký mới",
        resendActiveLabel = "Gửi lại mã OTP",
        lockedMessage = "Yêu cầu đăng ký đã bị khóa do thử sai quá nhiều lần. Vui lòng quay lại đăng ký để tạo yêu cầu mới.",
        expiredMessage = "Mã xác thực đã hết hạn. Vui lòng gửi lại mã mới hoặc quay lại đăng ký.",
        onBack = onBack,
        onSubmit = { if (canSubmit) model.verifyOtp(registrationId, otp) },
        onResend = { model.resendOtp(registrationId) },
        onExpiredRecovery = onNavigateToRegister
    )

    AuthMessage(model)
}

@Composable
internal fun OtpVerificationContent(
    title: String,
    email: String,
    otp: String,
    onOtpChange: (String) -> Unit,
    remainingSeconds: Long,
    cooldownSeconds: Long,
    isUncertainTimer: Boolean,
    isExpired: Boolean,
    isLocked: Boolean,
    remainingAttempts: Int?,
    busy: Boolean,
    canSubmit: Boolean,
    shakeTrigger: Int,
    expiredRecoveryLabel: String,
    resendActiveLabel: String,
    lockedMessage: String,
    expiredMessage: String,
    onBack: () -> Unit,
    onSubmit: () -> Unit,
    onResend: () -> Unit,
    onExpiredRecovery: () -> Unit
) {
    val minutes = remainingSeconds / 60
    val seconds = remainingSeconds % 60
    val timeFormatted = String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)

    AuthV2Background {
        val palette = AuthV2Theme.colors
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AuthBackButton(onBack = onBack)
                AuthBrandHeader(compact = true)
            }

            Spacer(Modifier.height(8.dp))

            AuthMascotStage(
                size = 152.dp,
                badgeRes = R.drawable.auth_badge_otp
            )

            Spacer(Modifier.height(10.dp))

            AuthCard(
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 24.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = palette.inkPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "Mã xác thực gồm 6 chữ số đã được gửi đến email:",
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = palette.inkSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(8.dp))

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.cardSubSurface,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        text = email,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.accentPrimary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }

                Spacer(Modifier.height(22.dp))

                AuthOtpBoxes(
                    otp = otp,
                    onOtpChange = onOtpChange,
                    enabled = !busy && !isExpired && !isLocked,
                    isError = isLocked || isExpired || remainingAttempts != null,
                    shakeTrigger = shakeTrigger,
                    modifier = Modifier.testTag("auth_otp_boxes")
                )

                Spacer(Modifier.height(18.dp))

                when {
                    isLocked -> {
                        OtpStatusBanner(text = lockedMessage, isError = true)
                    }
                    isUncertainTimer -> {
                        OtpStatusBanner(
                            text = "Thời hạn xác thực không thể xác định chính xác do đồng hồ thiết bị thay đổi. Vui lòng gửi lại mã mới để bảo đảm an toàn.",
                            isError = true
                        )
                    }
                    isExpired -> {
                        OtpStatusBanner(text = expiredMessage, isError = true)
                    }
                    else -> {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.secondaryButton.copy(alpha = 0.72f),
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Mã có hiệu lực trong: ",
                                    fontSize = 13.sp,
                                    color = palette.inkSecondary
                                )
                                Text(
                                    text = timeFormatted,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.accentPrimary
                                )
                            }
                        }

                        remainingAttempts?.let { remaining ->
                            Spacer(Modifier.height(10.dp))
                            OtpStatusBanner(
                                text = "Bạn còn $remaining lần thử.",
                                isError = true
                            )
                        }
                    }
                }

                Spacer(Modifier.height(22.dp))

                AuthPrimaryButton(
                    label = "Xác nhận mã OTP",
                    busy = busy,
                    enabled = canSubmit,
                    modifier = Modifier.testTag("auth_otp_submit"),
                    onClick = onSubmit
                )

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isLocked || isExpired) {
                        TextButton(onClick = onExpiredRecovery, enabled = !busy) {
                            Text(
                                text = expiredRecoveryLabel,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.accentPrimary
                            )
                        }
                    } else if (cooldownSeconds > 0L) {
                        Text(
                            text = "Gửi lại sau (${cooldownSeconds}s)",
                            fontSize = 13.sp,
                            color = palette.inkMuted,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        TextButton(
                            onClick = onResend,
                            enabled = !busy,
                            modifier = Modifier.semantics { contentDescription = "Gửi lại mã xác thực" }
                        ) {
                            Text(
                                text = resendActiveLabel,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.accentPrimary
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun OtpStatusBanner(text: String, isError: Boolean) {
    val palette = AuthV2Theme.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isError) palette.errorSurface else palette.cardSubSurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = text,
            color = if (isError) palette.errorInk else palette.inkSecondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        )
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
fun OtpVerificationLightPreview() {
    MoneyLensTheme(false) {
        OtpVerificationContent(
            title = "Xác thực tài khoản",
            email = "ban@moneylens.app",
            otp = "123",
            onOtpChange = {},
            remainingSeconds = 245L,
            cooldownSeconds = 0L,
            isUncertainTimer = false,
            isExpired = false,
            isLocked = false,
            remainingAttempts = null,
            busy = false,
            canSubmit = false,
            shakeTrigger = 0,
            expiredRecoveryLabel = "Quay lại đăng ký mới",
            resendActiveLabel = "Gửi lại mã OTP",
            lockedMessage = "",
            expiredMessage = "",
            onBack = {},
            onSubmit = {},
            onResend = {},
            onExpiredRecovery = {}
        )
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
fun OtpVerificationDarkPreview() {
    MoneyLensTheme(true) {
        OtpVerificationContent(
            title = "Xác thực tài khoản",
            email = "ban@moneylens.app",
            otp = "123",
            onOtpChange = {},
            remainingSeconds = 245L,
            cooldownSeconds = 0L,
            isUncertainTimer = false,
            isExpired = false,
            isLocked = false,
            remainingAttempts = null,
            busy = false,
            canSubmit = false,
            shakeTrigger = 0,
            expiredRecoveryLabel = "Quay lại đăng ký mới",
            resendActiveLabel = "Gửi lại mã OTP",
            lockedMessage = "",
            expiredMessage = "",
            onBack = {},
            onSubmit = {},
            onResend = {},
            onExpiredRecovery = {}
        )
    }
}
