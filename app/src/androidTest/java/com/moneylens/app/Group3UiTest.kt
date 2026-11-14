package com.moneylens.app

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.ui.screens.camera.*
import com.moneylens.app.ui.screens.profile.AccountSecurityScreen
import com.moneylens.app.ui.theme.MoneyLensTheme
import org.junit.*
import org.junit.Assert.*
import java.io.File

class Group3UiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var originals = emptyMap<String, Map<String, *>>()
    @Before fun snapshot() {
        originals = listOf("transactions", "moneylens_finance", "moneylens_onboarding", "moneylens_appearance").associateWith { base.getSharedPreferences(it, 0).all.toMap() }
    }
    @After fun unchanged() {
        originals.forEach { (name, values) -> assertEquals(name, values, base.getSharedPreferences(name, 0).all.toMap()) }
    }
    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(700)
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val dir = File(base.getExternalFilesDir(null), "ui-final/group3").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun show(security: Boolean, dark: Boolean, scale: Float, fixture: Boolean = false, back: () -> Unit = {}, capture: () -> Unit = {}) {
        compose.runOnUiThread { compose.activity.setContent {
            val density = LocalDensity.current
            androidx.compose.runtime.SideEffect {
                androidx.core.view.WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                MoneyLensTheme(dark) {
                    Scaffold { padding -> Box(Modifier.fillMaxSize().padding(padding)) {
                        if (security) AccountSecurityScreen(back)
                        else SnapInboxScreen(back, capture, if (fixture) listOf(
                            SnapInboxItem("1", "Hóa đơn cà phê", "18/10/2026 · 14:32"),
                            SnapInboxItem("2", "Giỏ hàng siêu thị", "17/10/2026 · 19:05", artwork = "cart"),
                            SnapInboxItem("3", "Sản phẩm đã chụp", "16/10/2026 · 09:12", artwork = "bag")) else emptyList())
                    } }
                }
            }
        } }
    }
    @Test fun productionProfileNavigationReturnsWithoutWrites() {
        val prefix = "group3_" + java.util.UUID.randomUUID()
        val fixture = object : android.content.ContextWrapper(base) {
            override fun getApplicationContext(): android.content.Context = this
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences("$prefix-$name", mode)
        }
        compose.runOnUiThread { compose.activity.setContent {
            CompositionLocalProvider(
                androidx.activity.compose.LocalActivityResultRegistryOwner provides compose.activity,
                androidx.compose.ui.platform.LocalContext provides fixture
            ) { MoneyLensTheme { com.moneylens.app.navigation.MoneyLensNavHost("profile") } }
        } }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Bảo mật"))
        compose.onNodeWithText("Bảo mật").performClick()
        compose.onNodeWithText("Bảo mật tài khoản").assertIsDisplayed()
        shot("security-production-light")
        compose.onNodeWithContentDescription("Quay lại").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Snap Inbox"))
        compose.onNodeWithText("Snap Inbox").performClick()
        compose.onNodeWithText("Chưa có ảnh").assertExists()
        shot("inbox-production-light")
        compose.onNodeWithContentDescription("Quay lại").performClick()
        compose.onNodeWithText("Bảo mật").assertExists()
        compose.runOnUiThread { compose.activity.setContent {} }
        compose.waitForIdle()
        for (name in listOf("transactions", "moneylens_finance", "moneylens_onboarding", "moneylens_appearance")) base.deleteSharedPreferences("$prefix-$name")
    }
    @Test fun securityLight() = security(false, 1f, "light")
    @Test fun securityDark() = security(true, 1f, "dark")
    @Test fun securityLarge() = security(false, 1.5f, "large")
    private fun security(dark: Boolean, scale: Float, suffix: String) {
        show(true, dark, scale)
        compose.onNodeWithText("Bảo mật tài khoản").assertExists()
        shot("security-$suffix")
        compose.onNodeWithText("Khóa bằng sinh trắc học").performScrollTo().performClick()
        compose.onNodeWithText("Đã hiểu").assertIsDisplayed().performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Đăng xuất khỏi tất cả thiết bị"))
        compose.onNodeWithText("Đăng xuất khỏi tất cả thiết bị").assertIsDisplayed()
        shot("security-$suffix-bottom")
    }
    @Test fun inboxLight() = inbox(false, 1f, "light")
    @Test fun inboxDark() = inbox(true, 1f, "dark")
    @Test fun inboxLarge() = inbox(false, 1.5f, "large")
    private fun inbox(dark: Boolean, scale: Float, suffix: String) {
        show(false, dark, scale)
        compose.onNodeWithText("Chưa có ảnh").assertExists()
        shot("inbox-empty-$suffix")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Chụp ảnh mới"))
        compose.onNodeWithText("Chụp ảnh mới").assertIsDisplayed()
        shot("inbox-empty-$suffix-bottom")
        show(false, dark, scale, fixture = true)
        shot("inbox-fixture-$suffix")
    }
    @Test fun fixtureFiltersSheetsAndCapture() {
        var captures = 0
        show(false, false, 1f, fixture = true, capture = { captures++ })
        shot("inbox-fixture-light")
        compose.onNodeWithText("Đã xử lý", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Chưa có ảnh").assertExists()
        compose.onNodeWithText("Tất cả").performClick()
        compose.onNodeWithText("Hóa đơn cà phê").performScrollTo().performClick()
        compose.onNodeWithText("Đóng").assertIsDisplayed()
        shot("inbox-item-sheet")
        compose.onNodeWithText("Đóng").performClick()
        compose.onNodeWithText("Sắp xếp").performScrollTo().performClick()
        shot("inbox-sort-sheet")
        compose.onNodeWithText("Cũ nhất trước").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Chụp ảnh mới"))
        compose.onNodeWithText("Chụp ảnh mới").performClick()
        compose.runOnIdle { assertEquals(1, captures) }
    }
}
