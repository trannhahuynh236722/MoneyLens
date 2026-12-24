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
fun RegistrationScreen(
    onBack: () -> Unit,
    onLogin: () -> Unit,
    onRegistered: (String) -> Unit = { onLogin() },
    onOtpRequested: (registrationId: String, email: String, expiresInSeconds: Long) -> Unit = { _, _, _ -> },
    model: AuthViewModel = viewModel()
) {
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    // Passwords intentionally stay out of saved instance state.
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var passwordFocused by remember { mutableStateOf(false) }
    var confirmFocused by remember { mutableStateOf(false) }

    LaunchedEffect(model.registeredEmail) {
        model.registeredEmail?.let { registered ->
            model.consumeRegistered()
            onRegistered(registered)
        }
    }
    LaunchedEffect(model.otpPendingState) {
        model.otpPendingState?.let { pending ->
            val regId = pending.registrationId
            val regEmail = pending.email
            val expiresIn = pending.expiresInSeconds
            model.consumeOtpPendingState()
            onOtpRequested(regId, regEmail, expiresIn)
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

            Spacer(Modifier.height(4.dp))

            AuthMascotStage(
                size = 132.dp,
                privacyShy = passwordFocused || confirmFocused
            )

            Spacer(Modifier.height(6.dp))

            AuthCard(
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 22.dp)
            ) {
                Text(
                    text = "Tạo tài khoản",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = palette.inkPrimary
                )
                Text(
                    text = "MoneyLens",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = palette.accentPrimary
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Bắt đầu quản lý thu chi dễ dàng cùng MoneyLens.",
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = palette.inkSecondary
                )

                Spacer(Modifier.height(18.dp))

                AuthInputField(
                    value = name,
                    onValueChange = { name = it },
                    label = "Họ và tên",
                    leadingIcon = AuthInputIcon.PERSON,
                    imeAction = ImeAction.Next,
                    modifier = Modifier.testTag("auth_register_name")
                )

                Spacer(Modifier.height(11.dp))

                AuthInputField(
                    value = email,
                    onValueChange = { email = it },
                    label = "Email",
                    leadingIcon = AuthInputIcon.EMAIL,
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                    modifier = Modifier.testTag("auth_register_email")
                )

                Spacer(Modifier.height(11.dp))

                AuthInputField(
                    value = password,
                    onValueChange = { password = it },
                    label = "Mật khẩu",
                    leadingIcon = AuthInputIcon.LOCK,
                    secure = true,
                    imeAction = ImeAction.Next,
                    onFocusChanged = { passwordFocused = it },
                    modifier = Modifier.testTag("auth_register_password")
                )

                Spacer(Modifier.height(11.dp))

                AuthInputField(
                    value = confirmation,
                    onValueChange = { confirmation = it },
                    label = "Xác nhận mật khẩu",
                    leadingIcon = AuthInputIcon.LOCK,
                    secure = true,
                    imeAction = ImeAction.Done,
                    onImeAction = { model.register(name, email, password, confirmation) },
                    onFocusChanged = { confirmFocused = it },
                    modifier = Modifier.testTag("auth_register_confirm")
                )

                Spacer(Modifier.height(20.dp))

                AuthPrimaryButton(
                    label = "Tạo tài khoản",
                    busy = model.busy,
                    modifier = Modifier.testTag("auth_register_submit")
                ) {
                    model.register(name, email, password, confirmation)
                }

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HorizontalDivider(
                        modifier = Modifier.weight(1f),
                        color = palette.cardBorder
                    )
                    Text(
                        text = "Hoặc đăng ký với",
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

                AuthSocialButtons(model, registration = true)

                Spacer(Modifier.height(10.dp))

                TextButton(
                    onClick = onLogin,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        text = "Đã có tài khoản? Đăng nhập",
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
fun RegistrationLightPreview() {
    MoneyLensTheme(false) { RegistrationScreen({}, {}) }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
fun RegistrationDarkPreview() {
    MoneyLensTheme(true) { RegistrationScreen({}, {}) }
}
