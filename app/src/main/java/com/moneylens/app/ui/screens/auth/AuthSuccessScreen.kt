package com.moneylens.app.ui.screens.auth

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.R
import com.moneylens.app.ui.theme.MoneyLensTheme

enum class AuthSuccessMode {
    REGISTER_VERIFIED,
    REGISTER_LEGACY,
    PASSWORD_RESET,
    LOGIN;

    companion object {
        fun fromRouteArg(raw: String?): AuthSuccessMode = when (raw?.lowercase()) {
            "register_verified" -> REGISTER_VERIFIED
            "register" -> REGISTER_LEGACY
            "password_reset" -> PASSWORD_RESET
            "login" -> LOGIN
            else -> REGISTER_VERIFIED
        }
    }
}

@Composable
fun AuthSuccessScreen(
    mode: AuthSuccessMode,
    email: String = "",
    onPrimaryAction: () -> Unit,
    onLocalMode: () -> Unit = {}
) {
    var revealed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { revealed = true }
    val checkScale by animateFloatAsState(
        targetValue = if (revealed) 1f else 0.55f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "auth_success_check_scale"
    )

    val (title, subtitle, ctaLabel) = when (mode) {
        AuthSuccessMode.REGISTER_VERIFIED -> Triple(
            "Xác thực thành công!",
            "Tài khoản của bạn đã sẵn sàng. Đăng nhập ngay để bắt đầu đồng bộ chi tiêu cùng MoneyLens.",
            "Đăng nhập ngay"
        )
        AuthSuccessMode.REGISTER_LEGACY -> Triple(
            "Đăng ký thành công!",
            "Chào mừng bạn gia nhập MoneyLens. Hãy đăng nhập để bắt đầu quản lý tài chính.",
            "Đăng nhập ngay"
        )
        AuthSuccessMode.PASSWORD_RESET -> Triple(
            "Đặt lại mật khẩu\nthành công!",
            "Mật khẩu mới đã được cập nhật an toàn. Vui lòng đăng nhập lại bằng mật khẩu mới.",
            "Đăng nhập ngay"
        )
        AuthSuccessMode.LOGIN -> Triple(
            "Chào mừng bạn\ntrở lại!",
            "Phiên đăng nhập đã sẵn sàng. Cùng MoneyLens theo dõi thu chi hôm nay nhé.",
            "Vào MoneyLens"
        )
    }

    AuthV2Background {
        val palette = AuthV2Theme.colors
        Box(modifier = Modifier.fillMaxSize()) {
            AuthConfettiOverlay()

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    AuthBrandHeader(compact = true)
                }

                Spacer(Modifier.height(14.dp))

                AuthMascotStage(
                    size = 180.dp,
                    badgeRes = R.drawable.auth_badge_success,
                    celebrating = true
                )

                Spacer(Modifier.height(14.dp))

                AuthCard(
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 26.dp)
                ) {
                    Image(
                        painter = painterResource(R.drawable.auth_badge_success),
                        contentDescription = null,
                        modifier = Modifier
                            .size(56.dp)
                            .align(Alignment.CenterHorizontally)
                            .graphicsLayer {
                                scaleX = checkScale
                                scaleY = checkScale
                            }
                    )

                    Spacer(Modifier.height(14.dp))

                    Text(
                        text = title,
                        fontSize = 26.sp,
                        lineHeight = 32.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.inkPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (email.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.successSurface,
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Text(
                                text = email,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.successInk,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = subtitle,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                        color = palette.inkSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(24.dp))

                    AuthPrimaryButton(
                        label = ctaLabel,
                        busy = false,
                        modifier = Modifier.testTag("auth_success_primary"),
                        onClick = onPrimaryAction
                    )

                    if (mode != AuthSuccessMode.LOGIN) {
                        Spacer(Modifier.height(10.dp))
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
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
fun AuthSuccessLightPreview() {
    MoneyLensTheme(false) {
        AuthSuccessScreen(
            mode = AuthSuccessMode.PASSWORD_RESET,
            email = "ban@moneylens.app",
            onPrimaryAction = {},
            onLocalMode = {}
        )
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
fun AuthSuccessDarkPreview() {
    MoneyLensTheme(true) {
        AuthSuccessScreen(
            mode = AuthSuccessMode.REGISTER_VERIFIED,
            email = "ban@moneylens.app",
            onPrimaryAction = {},
            onLocalMode = {}
        )
    }
}
