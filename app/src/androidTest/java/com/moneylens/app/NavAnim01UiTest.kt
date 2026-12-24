package com.moneylens.app

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.FinanceWallet
import com.moneylens.app.data.WalletKind
import com.moneylens.app.navigation.MoneyLensNavHost
import com.moneylens.app.ui.components.MoneyLensBottomBar
import com.moneylens.app.ui.theme.AppearanceMode
import com.moneylens.app.ui.theme.AppearanceSettings
import com.moneylens.app.ui.theme.LocalAppearanceSettings
import com.moneylens.app.ui.theme.MoneyLensAppTheme
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class NavAnim01UiTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "navanim01_" + UUID.randomUUID()
    private lateinit var fixture: Context
    private lateinit var root: File
    private var originals = emptyMap<String, Map<String, *>>()

    private val cameraGrantedOverride = mutableStateOf(true)
    private val fontScale = mutableFloatStateOf(1f)
    private var appearanceSettingsRef: AppearanceSettings? = null

    private val prefNames = listOf(
        "transactions",
        "moneylens_finance",
        "moneylens_onboarding",
        "moneylens_appearance",
        "moneylens_home"
    )

    @Before
    fun setup() {
        originals = prefNames.associateWith { base.getSharedPreferences(it, 0).all.toMap() }
        root = File(base.cacheDir, prefix).apply { mkdirs() }
        fixture = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences("$prefix-$name", mode)

            override fun getFilesDir() = File(root, "files").apply { mkdirs() }
            override fun getCacheDir() = File(root, "cache").apply { mkdirs() }

            override fun checkPermission(permission: String, pid: Int, uid: Int): Int {
                if (permission == Manifest.permission.CAMERA) {
                    return if (cameraGrantedOverride.value) {
                        PackageManager.PERMISSION_GRANTED
                    } else {
                        PackageManager.PERMISSION_DENIED
                    }
                }
                return super.checkPermission(permission, pid, uid)
            }
        }
        runBlocking {
            val finance = FinanceStore(fixture).apply { load() }
            finance.saveWallet(FinanceWallet("nav_w1", "Tiền mặt", WalletKind.CASH, 1_500_000L), true)
        }
    }

    @After
    fun teardown() {
        compose.runOnUiThread { compose.activity.setContent {} }
        compose.waitForIdle()
        for (name in prefNames) {
            assertEquals(
                "Original SharedPreferences '$name' must remain untouched",
                originals[name],
                base.getSharedPreferences(name, 0).all.toMap()
            )
            base.deleteSharedPreferences("$prefix-$name")
        }
        root.deleteRecursively()
    }

    private fun launchProductionNav(
        startDestination: String = "home",
        initialMode: AppearanceMode = AppearanceMode.LIGHT,
        cameraGranted: Boolean = true,
        scale: Float = 1f,
    ) {
        cameraGrantedOverride.value = cameraGranted
        fontScale.floatValue = scale
        runBlocking {
            AppearanceSettings(fixture).select(initialMode)
        }
        compose.runOnUiThread {
            compose.activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides compose.activity,
                    LocalContext provides fixture,
                    LocalDensity provides Density(density.density, fontScale.floatValue)
                ) {
                    MoneyLensAppTheme {
                        appearanceSettingsRef = LocalAppearanceSettings.current
                        MoneyLensNavHost(startDestination = startDestination)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun tab(label: String) = compose.onNode(
        hasContentDescription(label) and
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    )

    private fun assertOnlySelected(expectedLabel: String) {
        val all = listOf("Home", "Giao dịch", "Camera", "Thống kê", "Tài khoản")
        compose.onAllNodes(
            isSelected() and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        ).assertCountEquals(1)
        all.forEach { label ->
            if (label == expectedLabel) {
                tab(label).assertIsDisplayed().assertIsSelected()
            } else {
                tab(label).assertIsDisplayed().assertIsNotSelected()
            }
        }
    }

    private fun assertCameraCenteredAndFixed(baselineCenterX: Float) {
        val homeBounds = tab("Home").fetchSemanticsNode().boundsInRoot
        val profileBounds = tab("Tài khoản").fetchSemanticsNode().boundsInRoot
        val cameraBounds = tab("Camera").fetchSemanticsNode().boundsInRoot
        val expectedCenter = (homeBounds.left + profileBounds.right) / 2f
        assertEquals("Camera must remain horizontally centered", expectedCenter, cameraBounds.center.x, 2f)
        assertTrue(
            "Camera horizontal center must remain fixed (delta=${abs(cameraBounds.center.x - baselineCenterX)})",
            abs(cameraBounds.center.x - baselineCenterX) <= 2f
        )
    }

    private fun captureQaScreenshot(filename: String) {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(650)
        val image = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val dir = File(base.getExternalFilesDir(null), "qa/navigation-animation").apply { mkdirs() }
        File(dir, filename).outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        image.recycle()
    }

    @Test
    fun scenario1to5_allFiveDestinationsAndFixedCameraPosition() {
        launchProductionNav(initialMode = AppearanceMode.LIGHT, cameraGranted = true)
        assertOnlySelected("Home")
        val cameraCenterBaseline = tab("Camera").fetchSemanticsNode().boundsInRoot.center.x
        assertCameraCenteredAndFixed(cameraCenterBaseline)

        // Scenario 1 -> 2: Home -> Giao dịch
        tab("Giao dịch").performClick()
        compose.waitForIdle()
        assertOnlySelected("Giao dịch")
        assertCameraCenteredAndFixed(cameraCenterBaseline)

        // Scenario 3: Giao dịch -> Camera
        tab("Camera").performClick()
        compose.waitForIdle()
        assertOnlySelected("Camera")
        assertCameraCenteredAndFixed(cameraCenterBaseline)

        // Scenario 4: Camera -> Thống kê (bubble returns cleanly without touching Camera)
        tab("Thống kê").performClick()
        compose.waitForIdle()
        assertOnlySelected("Thống kê")
        assertCameraCenteredAndFixed(cameraCenterBaseline)

        // Scenario 5: Thống kê -> Tài khoản
        tab("Tài khoản").performClick()
        compose.waitForIdle()
        assertOnlySelected("Tài khoản")
        assertCameraCenteredAndFixed(cameraCenterBaseline)

        // Cross-dock transition back to Home (slot 4 -> slot 0, bubble avoids center Camera)
        tab("Home").performClick()
        compose.waitForIdle()
        assertOnlySelected("Home")
        assertCameraCenteredAndFixed(cameraCenterBaseline)
    }

    @Test
    fun scenario6_repeatedNavigation_andHomeReselectDoesNotDuplicateBackStack() {
        launchProductionNav(initialMode = AppearanceMode.LIGHT, cameraGranted = true)
        assertOnlySelected("Home")

        // Tap active Home multiple times
        repeat(3) {
            tab("Home").performClick()
            compose.waitForIdle()
        }
        assertOnlySelected("Home")

        // Tap Giao dịch repeatedly — launchSingleTop must prevent duplicate stack entries
        repeat(4) {
            tab("Giao dịch").performClick()
            compose.waitForIdle()
        }
        assertOnlySelected("Giao dịch")

        // Single Back key pops straight back to Home (start destination)
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        assertOnlySelected("Home")
    }

    @Test
    fun scenario7_cameraPermissionDenied_routesToEducationAndReturnsSafely() {
        launchProductionNav(initialMode = AppearanceMode.LIGHT, cameraGranted = false)
        assertOnlySelected("Home")

        tab("Camera").performClick()
        compose.waitForIdle()
        assertTrue(
            "Denied Camera permission must open PermissionScreen",
            compose.onAllNodesWithText("Cho phép truy cập\nCamera?").fetchSemanticsNodes().isNotEmpty()
        )

        // Dismiss back to Home safely
        compose.onNodeWithText("Để sau").performScrollTo().performClick()
        compose.waitForIdle()
        assertOnlySelected("Home")

        // Now grant permission and verify direct routing to Camera tab
        cameraGrantedOverride.value = true
        tab("Camera").performClick()
        compose.waitForIdle()
        assertOnlySelected("Camera")
    }

    @Test
    fun scenario8_lightDarkSystemThemeSwitching_preservesSelectionAndAlignment() {
        launchProductionNav(initialMode = AppearanceMode.LIGHT, cameraGranted = true)
        tab("Thống kê").performClick()
        compose.waitForIdle()
        assertOnlySelected("Thống kê")
        val baselineCenter = tab("Camera").fetchSemanticsNode().boundsInRoot.center.x

        runBlocking { appearanceSettingsRef?.select(AppearanceMode.DARK) }
        compose.waitForIdle()
        assertOnlySelected("Thống kê")
        assertCameraCenteredAndFixed(baselineCenter)

        tab("Tài khoản").performClick()
        compose.waitForIdle()
        assertOnlySelected("Tài khoản")

        runBlocking { appearanceSettingsRef?.select(AppearanceMode.SYSTEM) }
        compose.waitForIdle()
        assertOnlySelected("Tài khoản")
        assertCameraCenteredAndFixed(baselineCenter)

        runBlocking { appearanceSettingsRef?.select(AppearanceMode.LIGHT) }
        compose.waitForIdle()
        assertOnlySelected("Tài khoản")
        assertCameraCenteredAndFixed(baselineCenter)
    }

    @Test
    fun scenario9_rapidSwitching_narrow360dp_largeFont150_andDisabledAnimations() {
        // Part A: Rapid interrupted tab switches in production NavHost settle cleanly
        launchProductionNav(initialMode = AppearanceMode.LIGHT, cameraGranted = true)
        val rapidOrder = listOf("Tài khoản", "Giao dịch", "Thống kê", "Home", "Camera", "Thống kê", "Tài khoản", "Home")
        rapidOrder.forEach { label ->
            tab(label).performClick()
        }
        compose.waitForIdle()
        assertOnlySelected("Home")

        // Part B: 360dp width + 1.5x font scale + disabled animations fallback
        compose.runOnUiThread {
            compose.activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, 1.5f)
                ) {
                    MoneyLensTheme(darkTheme = false) {
                        var route by remember { mutableStateOf("home") }
                        Column(modifier = Modifier.width(360.dp)) {
                            Text(route, modifier = Modifier.testTag("narrow_route"))
                            Box(modifier = Modifier.fillMaxWidth()) {
                                MoneyLensBottomBar(
                                    currentRoute = route,
                                    animationsEnabled = false,
                                    onNavigate = { route = it.route }
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        val targets = listOf(
            "Home" to "home",
            "Giao dịch" to "transactions",
            "Camera" to "camera",
            "Thống kê" to "analytics",
            "Tài khoản" to "profile"
        )
        targets.forEach { (label, expectedRoute) ->
            tab(label).assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithTag("narrow_route").assertTextEquals(expectedRoute)
            compose.onAllNodes(
                isSelected() and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
            ).assertCountEquals(1)
        }

        // Verify zero overlap across all 5 slots & Camera label stays inside Camera bounds
        val bounds = targets.map { (label, _) -> tab(label).fetchSemanticsNode().boundsInRoot }
        for (i in 0 until bounds.lastIndex) {
            assertTrue(
                "Tab $i must not overlap tab ${i + 1}",
                bounds[i].right <= bounds[i + 1].left + 1f
            )
        }
        val cameraBounds = tab("Camera").fetchSemanticsNode().boundsInRoot
        val cameraLabel = compose.onNodeWithText("Camera", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("Camera label must fit inside Camera bounds at 360dp/1.5x", cameraLabel.bottom <= cameraBounds.bottom + 1f)
        assertTrue("Camera label must remain readable", cameraLabel.width > 0f && cameraLabel.height > 0f)
        assertTrue(compose.onAllNodesWithContentDescription("Home").fetchSemanticsNodes().size == 1)
    }

    @Test
    fun qaCaptureRequiredScreenshots_lightAndDark() {
        // Light mode screenshots (Home, Transactions, Camera, Statistics, Account)
        launchProductionNav(initialMode = AppearanceMode.LIGHT, cameraGranted = true)
        assertOnlySelected("Home")
        captureQaScreenshot("01_light_home.png")

        tab("Giao dịch").performClick()
        assertOnlySelected("Giao dịch")
        captureQaScreenshot("02_light_transactions.png")

        tab("Camera").performClick()
        assertOnlySelected("Camera")
        captureQaScreenshot("03_light_camera.png")

        tab("Thống kê").performClick()
        assertOnlySelected("Thống kê")
        captureQaScreenshot("04_light_statistics.png")

        tab("Tài khoản").performClick()
        assertOnlySelected("Tài khoản")
        captureQaScreenshot("05_light_account.png")

        // Dark mode screenshots (Home, Camera, Account)
        runBlocking { appearanceSettingsRef?.select(AppearanceMode.DARK) }
        compose.waitForIdle()

        tab("Home").performClick()
        assertOnlySelected("Home")
        captureQaScreenshot("06_dark_home.png")

        tab("Camera").performClick()
        assertOnlySelected("Camera")
        captureQaScreenshot("07_dark_camera.png")

        tab("Tài khoản").performClick()
        assertOnlySelected("Tài khoản")
        captureQaScreenshot("08_dark_account.png")
    }

    @Test
    fun qaRecordTransitionDemo() {
        launchProductionNav(initialMode = AppearanceMode.LIGHT, cameraGranted = true)
        assertOnlySelected("Home")
        Thread.sleep(750)

        tab("Giao dịch").performClick()
        compose.waitForIdle()
        Thread.sleep(750)

        tab("Thống kê").performClick()
        compose.waitForIdle()
        Thread.sleep(750)

        tab("Tài khoản").performClick()
        compose.waitForIdle()
        Thread.sleep(750)

        tab("Home").performClick()
        compose.waitForIdle()
        Thread.sleep(750)

        tab("Camera").performClick()
        compose.waitForIdle()
        Thread.sleep(750)

        tab("Home").performClick()
        compose.waitForIdle()
        Thread.sleep(750)
    }
}
