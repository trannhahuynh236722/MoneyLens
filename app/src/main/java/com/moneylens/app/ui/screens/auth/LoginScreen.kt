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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.ui.theme.MoneyLensTheme

@Composable
fun LoginScreen(
    onLocalMode: () -> Unit = {},
    onRegister: () -> Unit = {},
    onForgotPassword: () -> Unit = {},
    onAuthenticated: () -> Unit = {},
    initialNotice: String? = null,
    onNoticeConsumed: () -> Unit = {},
    model: AuthViewModel = viewModel(),
    onBack: () -> Unit
) {
    var email by rememberSaveable { mutableStateOf("") }
    // Passwords intentionally stay out of saved instance state.
    var password by remember { mutableStateOf("") }
    var rememberLogin by rememberSaveable { mutableStateOf(true) }
    var passwordFocused by remember { mutableStateOf(false) }
    var passwordVisible by remember { mutableStateOf(false) }

    LaunchedEffect(model.authenticated) {
        if (model.authenticated) onAuthenticated()
    }
    LaunchedEffect(initialNotice) {
        if (!initialNotice.isNullOrBlank()) {
            model.showMessage(initialNotice)
            onNoticeConsumed()
        }
    }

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

            Spacer(Modifier.height(6.dp))

            if (!com.moneylens.app.BuildConfig.DEBUG) {
                AuthMascotStage(
                    size = 148.dp,
                    privacyShy = passwordFocused && !passwordVisible
                )
            }

            Spacer(Modifier.height(8.dp))

            AuthCard(
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 24.dp)
            ) {
                Text(
                    text = "Chào mừng\ntrở lại!",
                    color = palette.inkPrimary,
                    fontSize = 27.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Tiếp tục theo dõi thu chi, ngân sách và mục tiêu của bạn.",
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = palette.inkSecondary
                )

                Spacer(Modifier.height(20.dp))

                AuthInputField(
                    value = email,
                    onValueChange = { email = it },
                    label = "Email",
                    leadingIcon = AuthInputIcon.EMAIL,
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                    modifier = Modifier.testTag("auth_login_email")
                )

                Spacer(Modifier.height(12.dp))

                AuthInputField(
                    value = password,
                    onValueChange = { password = it },
                    label = "Mật khẩu",
                    leadingIcon = AuthInputIcon.LOCK,
                    secure = true,
                    imeAction = ImeAction.Done,
                    onImeAction = { model.login(email, password, rememberLogin) },
                    onFocusChanged = { passwordFocused = it },
                    onVisibilityChanged = { passwordVisible = it },
                    modifier = Modifier.testTag("auth_login_password")
                )

                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    AuthCheckbox(
                        checked = rememberLogin,
                        onCheckedChange = { rememberLogin = it },
                        label = "Ghi nhớ đăng nhập"
                    )
                    TextButton(
                        onClick = onForgotPassword,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "Quên mật khẩu?",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.accentPrimary
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                AuthPrimaryButton(
                    label = "Đăng nhập",
                    busy = model.busy,
                    modifier = Modifier.testTag("auth_login_submit")
                ) {
                    model.login(email, password, rememberLogin)
                }

                Spacer(Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HorizontalDivider(
                        modifier = Modifier.weight(1f),
                        color = palette.cardBorder
                    )
                    Text(
                        text = "Hoặc đăng nhập với",
                        color = palette.inkMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 10.dp)
                    )
                    HorizontalDivider(
                        modifier = Modifier.weight(1f),
                        color = palette.cardBorder
                    )
                }

                Spacer(Modifier.height(14.dp))

                AuthSocialButtons(model)

                Spacer(Modifier.height(12.dp))

                TextButton(
                    onClick = onRegister,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        text = "Chưa có tài khoản? Đăng ký",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.inkSecondary
                    )
                }

                TextButton(
                    onClick = onLocalMode,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        text = "Tiếp tục sử dụng cục bộ",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accentPrimary
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }

    AuthMessage(model)
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
fun LoginLightPreview() {
    MoneyLensTheme(darkTheme = false) { LoginScreen {} }
}

@Preview(widthDp = 360, heightDp = 800)
@Composable
fun LoginDarkVerification() {
    MoneyLensTheme(darkTheme = true) { LoginScreen {} }
}
