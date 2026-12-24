package com.moneylens.app.ui.screens.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.ui.theme.MoneyLensTheme

@Composable
fun WelcomeScreen(
    onLogin: () -> Unit,
    onRegister: () -> Unit,
    onLocalMode: () -> Unit
) {
    AuthV2Background {
        val palette = AuthV2Theme.colors
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AuthBrandHeader()
                Surface(
                    onClick = onLocalMode,
                    shape = RoundedCornerShape(20.dp),
                    color = palette.cardSurface.copy(alpha = 0.72f),
                    modifier = Modifier.testTag("auth_welcome_skip")
                ) {
                    Text(
                        text = "Dùng ngay",
                        color = palette.inkSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            AuthMascotStage(
                size = 196.dp
            )

            Spacer(Modifier.height(16.dp))

            AuthCard(
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 26.dp)
            ) {
                Text(
                    text = "Chào mừng đến với\nMoneyLens",
                    color = palette.inkPrimary,
                    fontSize = 27.sp,
                    lineHeight = 33.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(10.dp))

                Text(
                    text = "Theo dõi thu chi nhẹ nhàng, quét hóa đơn thông minh và giữ ví tiền luôn gọn gàng.",
                    color = palette.inkSecondary,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(24.dp))

                AuthPrimaryButton(
                    label = "Đăng nhập",
                    busy = false,
                    modifier = Modifier.testTag("auth_welcome_login"),
                    onClick = onLogin
                )

                Spacer(Modifier.height(12.dp))

                AuthSecondaryButton(
                    label = "Tạo tài khoản mới",
                    modifier = Modifier.testTag("auth_welcome_register"),
                    onClick = onRegister
                )

                Spacer(Modifier.height(10.dp))

                TextButton(
                    onClick = onLocalMode,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .testTag("auth_welcome_local")
                ) {
                    Text(
                        text = "Tiếp tục sử dụng cục bộ",
                        color = palette.accentPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
fun WelcomeLightPreview() {
    MoneyLensTheme(darkTheme = false) {
        WelcomeScreen(onLogin = {}, onRegister = {}, onLocalMode = {})
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
fun WelcomeDarkPreview() {
    MoneyLensTheme(darkTheme = true) {
        WelcomeScreen(onLogin = {}, onRegister = {}, onLocalMode = {})
    }
}
