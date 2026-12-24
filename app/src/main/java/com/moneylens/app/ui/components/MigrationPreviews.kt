package com.moneylens.app.ui.components

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import com.moneylens.app.data.*
import com.moneylens.app.ui.screens.home.ManHinhTrangChu
import com.moneylens.app.ui.screens.auth.LoginScreen
import com.moneylens.app.ui.theme.MoneyLensTheme

@Preview(name = "Home Light 390", widthDp = 390, heightDp = 844)
@Preview(name = "Home Light 360", widthDp = 360, heightDp = 800)
@Composable
fun HomeLightPreview() {
    val context = LocalContext.current
    val store = remember { TransactionStore(context) }
    CompositionLocalProvider(LocalTransactionStore provides store) {
        MoneyLensTheme(darkTheme = false) { ManHinhTrangChu() }
    }
}
@Preview(name = "Home Dark 390", widthDp = 390, heightDp = 844)
@Preview(name = "Home Dark 360", widthDp = 360, heightDp = 800)
@Composable
fun HomeDarkPreview() {
    val context = LocalContext.current
    val store = remember { TransactionStore(context) }
    CompositionLocalProvider(LocalTransactionStore provides store) {
        MoneyLensTheme(darkTheme = true) { ManHinhTrangChu() }
    }
}
@Preview(name = "Login Light", widthDp = 390, heightDp = 844)
@Composable
fun LoginLightPreview() { MoneyLensTheme(darkTheme = false) { LoginScreen {} } }
@Preview(name = "Login Dark", widthDp = 360, heightDp = 800)
@Composable
fun LoginDarkPreview() { MoneyLensTheme(darkTheme = true) { LoginScreen {} } }
