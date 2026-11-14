package com.moneylens.app.ui.screens.auth

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.R
import com.moneylens.app.ui.components.*

@Composable
fun RegistrationScreen(onBack: () -> Unit, onLogin: () -> Unit, model: AuthViewModel = viewModel()) {
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    // Passwords intentionally stay out of saved instance state.
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    MoneyLensBackground {
        FigmaAsset("1d78a.svg", Modifier.align(Alignment.TopEnd).offset(x = 64.dp, y = (-58).dp).size(192.dp))
        FigmaAsset("2e1aa.svg", Modifier.offset(210.dp, 41.dp).size(164.dp))
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            AuthBack(onBack)
            Box(Modifier.fillMaxWidth().height(170.dp)) {
                Column(Modifier.padding(top = 3.dp)) {
                    Text("Tạo tài khoản", fontSize = 29.sp, fontWeight = FontWeight.Bold)
                    Text("MoneyLens", fontSize = 29.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                    Spacer(Modifier.height(10.dp))
                    Text("Bắt đầu quản lý thu chi dễ dàng\nvới MoneyLens.", fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Image(painterResource(R.drawable.moneylens_login_cat), null,
                    Modifier.align(Alignment.TopEnd).wrapContentSize(Alignment.TopStart, unbounded = true).offset(x = 20.dp, y = (-69).dp).size(205.dp))
            }
            AuthField(name, { name = it }, "Họ và tên", "auth-person-original.png.base64")
            Spacer(Modifier.height(12.dp))
            AuthField(email, { email = it }, "Email", "auth-email-original.png.base64", keyboardType = KeyboardType.Email)
            Spacer(Modifier.height(12.dp))
            AuthField(password, { password = it }, "Mật khẩu", "auth-password-original.png.base64", secure = true)
            Spacer(Modifier.height(12.dp))
            AuthField(confirmation, { confirmation = it }, "Xác nhận mật khẩu", "auth-password-original.png.base64", secure = true)
            Spacer(Modifier.height(29.dp))
            AuthButton("Tạo tài khoản", model.busy) { model.register(name, email, password, confirmation) }
            Text("Hoặc đăng ký với", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 22.dp))
            AuthSocialButtons(model, registration = true)
            TextButton(onClick = onLogin, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp)) {
                Text("Đã có tài khoản? Đăng nhập", fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary)
            }
        }
    }
    AuthMessage(model)
}

@Composable
fun PasswordResetScreen(onBack: () -> Unit, model: AuthViewModel = viewModel()) {
    var email by rememberSaveable { mutableStateOf("") }
    MoneyLensBackground {
        FigmaAsset("1d78a.svg", Modifier.align(Alignment.TopEnd).offset(x = 64.dp, y = (-58).dp).size(192.dp))
        FigmaAsset("0d69f.svg", Modifier.offset(199.dp, 607.dp).size(116.dp))
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth()) { AuthBack(onBack) }
            Spacer(Modifier.height(4.dp))
            Box(Modifier.size(154.dp)) {
                FigmaAsset("3eef6.svg", Modifier.fillMaxSize())
                FigmaAsset("f9957.svg", Modifier.offset(70.dp, 60.dp).size(14.dp))
                FigmaAsset("97b11.svg", Modifier.offset(63.dp, 74.dp).size(28.dp, 13.dp))
                FigmaAsset("4fb58.svg", Modifier.offset(61.dp, 78.dp).size(32.dp, 6.dp))
            }
            Spacer(Modifier.height(32.dp))
            Text("Quên mật khẩu?", fontSize = 27.sp, fontWeight = FontWeight.Bold)
            Text("Nhập email đã đăng ký để nhận\nhướng dẫn đặt lại mật khẩu.", textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 24.sp,
                modifier = Modifier.padding(top = 24.dp, bottom = 42.dp))
            AuthField(email, { email = it }, "Email của bạn", "auth-email-original.png.base64", keyboardType = KeyboardType.Email)
            Spacer(Modifier.height(26.dp))
            AuthButton("Gửi hướng dẫn", model.busy) { model.reset(email) }
            Spacer(Modifier.height(32.dp))
        }
    }
    AuthMessage(model)
}

@Composable
internal fun AuthBack(onBack: () -> Unit, asset: String = "66c51.svg") {
    IconButton(onClick = onBack, Modifier.padding(top = 20.dp, bottom = 8.dp)
        .semantics { contentDescription = "Quay lại" }) {
        val login = asset == "auth-login-back-original.png.base64"
        // Text-node PNG exports are cropped to painted glyph bounds, not their text boxes.
        FigmaAsset(asset, Modifier.offset(x = if (login) (-14).dp else (-16).dp)
            .size(if (login) 10.32.dp else 12.5.dp, if (login) 16.22.dp else 22.5.dp),
            tint = MaterialTheme.colorScheme.onBackground)
    }
}

@Composable
internal fun AuthField(value: String, onChange: (String) -> Unit, hint: String,
                       iconAsset: String? = null, secure: Boolean = false,
                       keyboardType: KeyboardType = KeyboardType.Text) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth().height(55.dp), singleLine = true,
        placeholder = { Text(hint, fontSize = 14.sp) }, shape = RoundedCornerShape(16.dp),
        leadingIcon = iconAsset?.let { asset -> {
            val emailIcon = asset == "auth-email-original.png.base64"
            val passwordIcon = asset == "auth-password-original.png.base64"
            FigmaAsset(asset, Modifier.size(
                if (passwordIcon) 13.16.dp else if (emailIcon) 17.dp else 10.68.dp,
                if (emailIcon) 17.dp else if (passwordIcon) 12.73.dp else 12.83.dp),
                tint = if (emailIcon) null else MaterialTheme.colorScheme.onSurfaceVariant)
        } },
        trailingIcon = if (secure) { {
            IconButton(onClick = { visible = !visible }) {
                Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    if (visible) "Ẩn mật khẩu" else "Hiện mật khẩu")
            }
        } } else null,
        visualTransformation = if (secure && !visible) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secure) KeyboardType.Password else keyboardType),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline))
}

@Composable
internal fun AuthButton(label: String, busy: Boolean, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().height(54.dp), enabled = !busy, shape = RoundedCornerShape(16.dp)) {
        if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        else Text(label, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@Composable
internal fun AuthSocialButtons(model: AuthViewModel, registration: Boolean = false) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        listOf("Google", "Facebook").forEach { provider ->
            FilledTonalButton(onClick = { model.social(provider) }, enabled = !model.busy,
                modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = if (registration) MaterialTheme.colorScheme.surface
                    else MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSurface)) {
                Text(if (registration) (if (provider == "Google") "G Google" else "f Facebook") else provider)
            }
        }
    }
}

@Composable
internal fun AuthMessage(model: AuthViewModel) {
    model.message?.let { MoneyLensNotice(it, model::dismissMessage) }
}

@androidx.compose.ui.tooling.preview.Preview(widthDp = 390, heightDp = 844)
@Composable
fun RegistrationLightPreview() { com.moneylens.app.ui.theme.MoneyLensTheme(false) { RegistrationScreen({}, {}) } }

@androidx.compose.ui.tooling.preview.Preview(widthDp = 360, heightDp = 800)
@Composable
fun ResetDarkPreview() { com.moneylens.app.ui.theme.MoneyLensTheme(true) { PasswordResetScreen({}) } }
