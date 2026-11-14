package com.moneylens.app.ui.screens.auth

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.R
import com.moneylens.app.ui.components.*

@Composable
fun LoginScreen(
    onLocalMode: () -> Unit = {},
    onRegister: () -> Unit = {},
    onForgotPassword: () -> Unit = {},
    onAuthenticated: () -> Unit = {},
    model: AuthViewModel = viewModel(),
    onBack: () -> Unit
) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var rememberLogin by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(model.authenticated) { if (model.authenticated) onAuthenticated() }
    MoneyLensBackground {
        FigmaAsset("74d47.svg", Modifier.offset(224.dp, 53.dp).size(136.dp))
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 25.dp)) {
            Box(Modifier.fillMaxWidth().height(220.dp)) {
                AuthBack(onBack, "auth-login-back-original.png.base64")
                Image(painterResource(R.drawable.moneylens_login_cat), contentDescription = null,
                    modifier = Modifier.align(Alignment.TopEnd).wrapContentSize(Alignment.TopStart, unbounded = true).offset(x = 63.dp, y = (-29).dp).size(324.dp))
            }
            Text("Chào mừng\ntrở lại!", color = MaterialTheme.colorScheme.onBackground,
                fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold)
            Text("tiếp tục theo dõi thu chi,\nngân sách và mục tiêu của bạn.",
                fontSize = 15.sp, lineHeight = 23.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp, bottom = 28.dp))
            AuthField(email, { email = it }, "Email", keyboardType = KeyboardType.Email)
            Spacer(Modifier.height(14.dp))
            AuthField(password, { password = it }, "Mật khẩu", secure = true)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = rememberLogin, onCheckedChange = { rememberLogin = it },
                    modifier = Modifier.semantics { contentDescription = "Ghi nhớ đăng nhập" })
                Text("Ghi nhớ đăng nhập", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onForgotPassword) { Text("Quên mật khẩu?", fontSize = 11.sp, color = MaterialTheme.colorScheme.secondary) }
            }
            Spacer(Modifier.height(16.dp))
            AuthButton("Đăng nhập", model.busy) { model.login(email, password, rememberLogin) }
            Text("Hoặc đăng nhập với", modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            AuthSocialButtons(model)
            TextButton(onClick = onRegister,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp)) {
                Text("Chưa có tài khoản? Đăng ký", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onLocalMode, Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                Text("Tiếp tục sử dụng cục bộ", color = MaterialTheme.colorScheme.secondary)
            }
        }
    }
    AuthMessage(model)
}

@androidx.compose.ui.tooling.preview.Preview(widthDp = 360, heightDp = 800)
@Composable
fun LoginDarkVerification() {
    com.moneylens.app.ui.theme.MoneyLensTheme(darkTheme = true) { LoginScreen {} }
}
