package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.core.view.WindowCompat
import com.moneylens.app.data.*
import com.moneylens.app.navigation.MoneyLensNavHost
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.UUID

/** Production screens + production NavHost in MainActivity, with isolated real preferences/files. */
class Group2AppUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "group2_" + UUID.randomUUID()
    private lateinit var fixture: Context
    private lateinit var root: File
    private var originals = emptyMap<String, Map<String, *>>()

    @Before fun prepare() {
        originals = listOf("transactions", "moneylens_finance", "moneylens_onboarding", "moneylens_appearance")
            .associateWith { base.getSharedPreferences(it, 0).all.toMap() }
        root = File(base.cacheDir, prefix).apply { mkdirs() }
        fixture = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences("$prefix-$name", mode)
            override fun getFilesDir() = File(root, "files").apply { mkdirs() }
            override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        }
        runBlocking {
            val finance = FinanceStore(fixture).apply { load() }
            assertNull(finance.saveWallet(FinanceWallet("qa", "Tiền mặt", WalletKind.CASH, 500000), true))
        }
    }
    @After fun cleanup() {
        compose.runOnUiThread { compose.activity.setContent {} }
        compose.waitForIdle()
        for (name in listOf("transactions", "moneylens_finance", "moneylens_onboarding", "moneylens_appearance")) {
            assertEquals("Original $name must not change", originals[name], base.getSharedPreferences(name, 0).all.toMap())
            base.deleteSharedPreferences("$prefix-$name")
        }
        root.deleteRecursively()
    }

    private val dark = mutableStateOf(false)
    private val scale = mutableFloatStateOf(1f)
    private fun launch(route: String, night: Boolean = false, font: Float = 1f) {
        dark.value = night
        scale.floatValue = font
        compose.runOnUiThread {
            compose.activity.setContent {
                val density = LocalDensity.current
                SideEffect {
                    WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView).apply {
                        isAppearanceLightStatusBars = !dark.value
                        isAppearanceLightNavigationBars = !dark.value
                    }
                }
                CompositionLocalProvider(androidx.activity.compose.LocalActivityResultRegistryOwner provides compose.activity,
                    LocalContext provides fixture,
                    LocalDensity provides Density(density.density, scale.floatValue)) {
                    MoneyLensTheme(dark.value) { MoneyLensNavHost(startDestination = route) }
                }
            }
        }
        compose.waitForIdle()
    }
    private fun screenshot(name: String) {
        compose.waitForIdle()
        // Wait for asynchronous bundled SVG/PNG decoding, beyond first composition.
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(700)
        val image = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val dir = File(base.getExternalFilesDir(null), "ui-final/group2").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
    private fun tab(label: String) = compose.onNode(hasContentDescription(label) and
        SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Tab))
    private fun saveButton() = compose.onNodeWithText("Lưu giao dịch")
    private fun selectWallet() {
        compose.onNodeWithText("Ví thanh toán", substring = true).performClick()
        val nodes = compose.onAllNodesWithText("Tiền mặt")
        val count = nodes.fetchSemanticsNodes().size
        if (count > 0) nodes[count - 1].performClick()
    }
    private fun confirmation(photo: String = "") =
        "ai_confirmation?photoPath=" + android.net.Uri.encode(photo) +
            "&amount=185000&merchant=Highlands%20Coffee&date=09%2F11%2F2026&note=QA"

    @Test fun realAppTabsLightDarkAndLargeText() {
        launch("home")
        for ((night, font, suffix) in listOf(Triple(false, 1f, "light"), Triple(true, 1f, "dark"), Triple(false, 1.5f, "large"))) {
            compose.runOnIdle { dark.value = night; scale.floatValue = font }
            for ((label, file) in listOf("Home" to "home", "Giao dịch" to "transactions", "Thống kê" to "analytics", "Tài khoản" to "profile")) {
                tab(label).assertIsDisplayed().performClick().assertIsSelected()
                listOf("Home", "Giao dịch", "Camera", "Thống kê", "Tài khoản").forEach { other ->
                    if (other == label) tab(other).assertIsSelected() else tab(other).assertIsNotSelected()
                }
                compose.onAllNodesWithContentDescription("Home").assertCountEquals(1)
                val camera = tab("Camera").fetchSemanticsNode().boundsInRoot
                val barLeft = tab("Home").fetchSemanticsNode().boundsInRoot.left
                val barRight = tab("Tài khoản").fetchSemanticsNode().boundsInRoot.right
                assertEquals("Camera centered", (barLeft + barRight) / 2f, camera.center.x, 2f)
                screenshot("$file-$suffix")
            }
        }
        tab("Camera").performClick()
        compose.waitForIdle()
        // Permission education is a valid real-app outcome; source CameraX behavior is unchanged.
        assertTrue(compose.onAllNodesWithText("Cho phép truy cập\nCamera?").fetchSemanticsNodes().isNotEmpty() ||
            compose.onAllNodesWithText("Camera").fetchSemanticsNodes().isNotEmpty())
        screenshot("camera-entry")
    }

    @Test fun successfulSaveViewOpensPersistedTransaction() {
        launch(confirmation())
        selectWallet()
        saveButton().performScrollTo().performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithTag("receipt-save-success").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("185.000đ · Highlands Coffee").assertIsDisplayed()
        screenshot("success-light")
        compose.runOnIdle { dark.value = true }
        screenshot("success-dark")
        compose.onNodeWithText("Xem giao dịch").assertIsDisplayed()
        compose.onNodeWithText("Xem giao dịch").performClick()
        compose.onNodeWithTag("receipt-save-success").assertDoesNotExist()
        assertTrue(compose.onAllNodesWithText("Highlands Coffee").fetchSemanticsNodes().isNotEmpty())
        val tx = TransactionStore(fixture)
        runBlocking { tx.load() }
        assertEquals(1, tx.transactions.size)
        assertEquals("Highlands Coffee", tx.transactions.single().title)
        assertEquals(185000L, tx.transactions.single().amount)
        val finance = FinanceStore(fixture)
        runBlocking { finance.load() }
        assertEquals("qa", finance.state.assignments[tx.transactions.single().id])
        screenshot("transaction-detail")
    }

    @Test fun dismissReopenAndHomeDoNotSaveTwice() {
        launch(confirmation())
        selectWallet()
        saveButton().performScrollTo().performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithTag("receipt-save-success").fetchSemanticsNodes().isNotEmpty() }
        // Native Back dismisses the modal and reveals the saved form, without enabling a second INSERT.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        compose.onNodeWithTag("receipt-save-success").assertDoesNotExist()
        saveButton().assertIsNotEnabled()
        compose.onNodeWithText("Xem kết quả đã lưu").performScrollTo().performClick()
        compose.onNodeWithTag("receipt-save-success").assertExists()
        compose.onNodeWithText("Về trang chủ").performClick()
        compose.onNodeWithText("Thêm nhanh").assertExists()
        tab("Home").assertIsSelected()
        val tx = TransactionStore(fixture)
        runBlocking { tx.load() }
        assertEquals(1, tx.transactions.size)
        screenshot("home-after-success")
    }

    @Test fun successAtLargeTextKeepsBothActionsReachable() {
        launch(confirmation(), night = true, font = 1.5f)
        selectWallet()
        saveButton().performScrollTo().performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithTag("receipt-save-success").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Xem giao dịch").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Về trang chủ").performScrollTo().assertIsDisplayed()
        val heading = compose.onNodeWithText("Lưu giao dịch thành công!").fetchSemanticsNode().boundsInRoot
        val density = compose.activity.resources.displayMetrics.density
        assertTrue("Dialog must inherit 150% font scale", heading.height / density > 30f)
        screenshot("success-dark-large")
        compose.onNodeWithText("Về trang chủ").performClick()
        tab("Home").assertIsSelected()
    }

    @Test fun repositoryErrorNeverShowsSuccess() {
        launch(confirmation(File(fixture.cacheDir, "missing.jpg").path))
        selectWallet()
        saveButton().performScrollTo().performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Đã hiểu").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("receipt-save-success").assertDoesNotExist()
        val tx = TransactionStore(fixture)
        runBlocking { tx.load() }
        assertTrue(tx.transactions.isEmpty())
        screenshot("save-error")
        compose.onNodeWithText("Đã hiểu").performClick()
        saveButton().assertIsEnabled()
    }
}
