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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.R
import com.moneylens.app.ui.theme.MoneyLensTheme

@Composable
fun ResetPasswordScreen(
    newPassword: String,
    onNewPasswordChange: (String) -> Unit,
    confirmPassword: String,
    onConfirmPasswordChange: (String) -> Unit,
    busy: Boolean,
    onBack: () -> Unit,
    onSubmit: () -> Unit
) {
    var passwordFocused by remember { mutableStateOf(false) }
    var confirmFocused by remember { mutableStateOf(false) }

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

            Spacer(Modifier.height(10.dp))

            AuthMascotStage(
                size = 156.dp,
                badgeRes = R.drawable.auth_badge_reset,
                privacyShy = passwordFocused || confirmFocused
            )

            Spacer(Modifier.height(10.dp))

            AuthCard(
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 24.dp)
            ) {
                Text(
                    text = "Đặt lại mật khẩu",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = palette.inkPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "Tạo mật khẩu mới an toàn cho tài khoản của bạn (tối thiểu 8 ký tự).",
                    textAlign = TextAlign.Center,
                    color = palette.inkSecondary,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(20.dp))

                AuthInputField(
                    value = newPassword,
                    onValueChange = onNewPasswordChange,
                    label = "Mật khẩu mới",
                    leadingIcon = AuthInputIcon.LOCK,
                    secure = true,
                    imeAction = ImeAction.Next,
                    onFocusChanged = { passwordFocused = it },
                    modifier = Modifier.testTag("auth_reset_new_password")
                )

                Spacer(Modifier.height(12.dp))

                AuthInputField(
                    value = confirmPassword,
                    onValueChange = onConfirmPasswordChange,
                    label = "Xác nhận mật khẩu mới",
                    leadingIcon = AuthInputIcon.LOCK,
                    secure = true,
                    imeAction = ImeAction.Done,
                    onImeAction = {
                        if (newPassword.isNotBlank() && confirmPassword.isNotBlank() && !busy) {
                            onSubmit()
                        }
                    },
                    onFocusChanged = { confirmFocused = it },
                    modifier = Modifier.testTag("auth_reset_confirm_password")
                )

                Spacer(Modifier.height(12.dp))

                val lengthOk = newPassword.length >= 8
                val matches = confirmPassword.isNotEmpty() && newPassword == confirmPassword
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (lengthOk && matches) palette.successSurface else palette.cardSubSurface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = when {
                            lengthOk && matches -> "Mật khẩu hợp lệ và khớp nhau"
                            lengthOk -> "Độ dài đạt chuẩn (tối thiểu 8 ký tự)"
                            else -> "Gợi ý: sử dụng tối thiểu 8 ký tự để bảo vệ tài khoản"
                        },
                        color = if (lengthOk && matches) palette.successInk else palette.inkSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }

                Spacer(Modifier.height(22.dp))

                AuthPrimaryButton(
                    label = "Hoàn tất đặt lại mật khẩu",
                    busy = busy,
                    enabled = newPassword.isNotBlank() && confirmPassword.isNotBlank() && !busy,
                    modifier = Modifier.testTag("auth_reset_submit"),
                    onClick = onSubmit
                )
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
fun ResetPasswordLightPreview() {
    MoneyLensTheme(false) {
        ResetPasswordScreen(
            newPassword = "",
            onNewPasswordChange = {},
            confirmPassword = "",
            onConfirmPasswordChange = {},
            busy = false,
            onBack = {},
            onSubmit = {}
        )
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
fun ResetPasswordDarkPreview() {
    MoneyLensTheme(true) {
        ResetPasswordScreen(
            newPassword = "",
            onNewPasswordChange = {},
            confirmPassword = "",
            onConfirmPasswordChange = {},
            busy = false,
            onBack = {},
            onSubmit = {}
        )
    }
}
