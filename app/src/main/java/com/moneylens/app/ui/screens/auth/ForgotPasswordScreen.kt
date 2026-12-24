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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.R
import com.moneylens.app.ui.theme.MoneyLensTheme

@Composable
fun ForgotPasswordScreen(
    email: String,
    onEmailChange: (String) -> Unit,
    busy: Boolean,
    onBack: () -> Unit,
    onSubmit: () -> Unit
) {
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
                size = 160.dp,
                badgeRes = R.drawable.auth_badge_mail
            )

            Spacer(Modifier.height(12.dp))

            AuthCard(
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 26.dp)
            ) {
                Text(
                    text = "Quên mật khẩu?",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = palette.inkPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(10.dp))

                Text(
                    text = "Nhập email tài khoản của bạn để nhận mã xác thực OTP đặt lại mật khẩu.",
                    textAlign = TextAlign.Center,
                    color = palette.inkSecondary,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(22.dp))

                AuthInputField(
                    value = email,
                    onValueChange = onEmailChange,
                    label = "Email của bạn",
                    leadingIcon = AuthInputIcon.EMAIL,
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Done,
                    onImeAction = {
                        if (email.isNotBlank() && !busy) onSubmit()
                    },
                    modifier = Modifier.testTag("auth_forgot_email")
                )

                Spacer(Modifier.height(22.dp))

                AuthPrimaryButton(
                    label = "Gửi mã xác nhận",
                    busy = busy,
                    enabled = email.isNotBlank() && !busy,
                    modifier = Modifier.testTag("auth_forgot_submit"),
                    onClick = onSubmit
                )

                Spacer(Modifier.height(12.dp))

                TextButton(
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        text = "Nhớ mật khẩu rồi? Quay lại đăng nhập",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accentPrimary
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
fun ForgotPasswordLightPreview() {
    MoneyLensTheme(darkTheme = false) {
        ForgotPasswordScreen(
            email = "ban@moneylens.app",
            onEmailChange = {},
            busy = false,
            onBack = {},
            onSubmit = {}
        )
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
fun ForgotPasswordDarkPreview() {
    MoneyLensTheme(darkTheme = true) {
        ForgotPasswordScreen(
            email = "ban@moneylens.app",
            onEmailChange = {},
            busy = false,
            onBack = {},
            onSubmit = {}
        )
    }
}
