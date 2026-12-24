package com.moneylens.app

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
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
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.FinanceWallet
import com.moneylens.app.data.WalletKind
import com.moneylens.app.navigation.MoneyLensNavHost
import com.moneylens.app.ui.components.AccountAvatarIcon
import com.moneylens.app.ui.components.BarsChartIcon
import com.moneylens.app.ui.components.CameraLensIcon
import com.moneylens.app.ui.components.HomeModernIcon
import com.moneylens.app.ui.components.MoneyLensBottomBar
import com.moneylens.app.ui.components.ReceiptLedgerIcon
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
class NavAnim02UiTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "navanim02_" + UUID.randomUUID()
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
            finance.saveWallet(FinanceWallet("nav2_w1", "Tiền mặt", WalletKind.CASH, 1_800_000L), true)
        }
    }

    @After
    fun teardown() {
        compose.mainClock.autoAdvance = true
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

    private fun qaDir(): File =
        File(base.getExternalFilesDir(null), "qa/navigation-animation-v2").apply { mkdirs() }

    private fun saveBitmap(bitmap: Bitmap, filename: String) {
        File(qaDir(), filename).outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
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

    private fun assertCameraFixed(baselineCenterX: Float) {
        val homeBounds = tab("Home").fetchSemanticsNode().boundsInRoot
        val profileBounds = tab("Tài khoản").fetchSemanticsNode().boundsInRoot
        val cameraBounds = tab("Camera").fetchSemanticsNode().boundsInRoot
        val expectedCenter = (homeBounds.left + profileBounds.right) / 2f
        assertEquals("Camera must stay centered", expectedCenter, cameraBounds.center.x, 2f)
        assertTrue(
            "Camera center X shifted by ${abs(cameraBounds.center.x - baselineCenterX)}",
            abs(cameraBounds.center.x - baselineCenterX) <= 2f
        )
    }

    private fun captureScreen(filename: String) {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(700)
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        saveBitmap(shot, filename)
        shot.recycle()
    }

    /**
     * Section 10: Real deterministic intermediate-frame verification using Compose test clock.
     * Proves continuous bubble movement, active icon elevation (18-24dp), curved dock notch
     * pixel displacement, and fixed Camera horizontal position at 0%, 25%, 50%, 75%, 100%.
     */
    @Test
    fun scenario01_intermediateFrames_proveContinuousNotchAndBubbleMorphing() {
        compose.mainClock.autoAdvance = false
        var densityPx = 1f

        compose.runOnUiThread {
            compose.activity.setContent {
                val density = LocalDensity.current
                densityPx = density.density
                MoneyLensTheme(darkTheme = false) {
                    var route by remember { mutableStateOf("home") }
                    Box(
                        modifier = Modifier
                            .width(390.dp)
                            .background(Color(0xFFFAF8F3))
                            .padding(top = 18.dp)
                            .testTag("anim_probe_root")
                    ) {
                        MoneyLensBottomBar(
                            currentRoute = route,
                            animationsEnabled = true,
                            onNavigate = { route = it.route }
                        )
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(120)

        val cameraBaselineX = tab("Camera").fetchSemanticsNode().boundsInRoot.center.x
        val homeStartBubbleX = compose.onNodeWithTag("nav_active_bubble").fetchSemanticsNode().boundsInRoot.center.x
        val txStartIconTop = compose.onNodeWithTag("nav_icon_transactions", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        val homeStartIconTop = compose.onNodeWithTag("nav_icon_home", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top

        // Verify Home starts elevated above inactive Giao dịch icon (~22dp)
        assertTrue(
            "Active Home icon must start elevated above inactive icons",
            (txStartIconTop - homeStartIconTop) >= 18f * densityPx
        )

        // Frame 0%
        val img0 = compose.onNodeWithTag("anim_probe_root").captureToImage().asAndroidBitmap()
        saveBitmap(img0, "frame_00_start.png")

        // Trigger Home -> Giao dịch transition and sample 25%, 50%, 75%, 100%
        tab("Giao dịch").performClick()

        val bubbleXs = mutableListOf(homeStartBubbleX)
        val txIconTops = mutableListOf(txStartIconTop)
        val homeIconTops = mutableListOf(homeStartIconTop)
        val notchPixelCenterXs = mutableListOf<Float>()

        fun sampleNotchCenterX(bmp: Bitmap): Float {
            val dockBounds = compose.onNodeWithTag("nav_dock_canvas").fetchSemanticsNode().boundsInRoot
            // Sample just below dock top edge (headroom 26dp + 6dp into dock = 32dp from dock canvas top)
            val probeY = (dockBounds.top + 32f * densityPx).toInt().coerceIn(0, bmp.height - 1)
            val leftX = (dockBounds.left + 14f * densityPx).toInt().coerceIn(0, bmp.width - 1)
            val rightX = (dockBounds.right - 14f * densityPx).toInt().coerceAtMost(bmp.width - 1)
            // Dock pixel is dark #28292A; inside the notch cutout, pixels are Cream/Bubble (much brighter!)
            val brightXs = mutableListOf<Int>()
            for (x in leftX..rightX) {
                val pixel = bmp.getPixel(x, probeY)
                val r = android.graphics.Color.red(pixel)
                val g = android.graphics.Color.green(pixel)
                val b = android.graphics.Color.blue(pixel)
                // Dock dark is ~(40,41,42); cream/bubble is > 110 brightness
                if ((r + g + b) / 3 > 95) {
                    brightXs.add(x)
                }
            }
            // Exclude central Camera area? No, probe is on left half [0..cameraLeft] for Home->Transactions
            val cameraLeft = tab("Camera").fetchSemanticsNode().boundsInRoot.left.toInt()
            val leftHalfBright = brightXs.filter { it < cameraLeft }
            assertTrue("Curved notch cutout must be visible at probeY=$probeY", leftHalfBright.isNotEmpty())
            return leftHalfBright.average().toFloat()
        }

        notchPixelCenterXs.add(sampleNotchCenterX(img0))
        img0.recycle()

        val stepLabels = listOf(110L to "frame_25.png", 110L to "frame_50.png", 120L to "frame_75.png", 420L to "frame_100_settled.png")
        for ((deltaMs, filename) in stepLabels) {
            compose.mainClock.advanceTimeBy(deltaMs)
            assertCameraFixed(cameraBaselineX)
            val bubbleX = compose.onNodeWithTag("nav_active_bubble").fetchSemanticsNode().boundsInRoot.center.x
            val txTop = compose.onNodeWithTag("nav_icon_transactions", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            val homeTop = compose.onNodeWithTag("nav_icon_home", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            bubbleXs.add(bubbleX)
            txIconTops.add(txTop)
            homeIconTops.add(homeTop)
            val bmp = compose.onNodeWithTag("anim_probe_root").captureToImage().asAndroidBitmap()
            notchPixelCenterXs.add(sampleNotchCenterX(bmp))
            saveBitmap(bmp, filename)
            bmp.recycle()
        }

        // Assert strictly progressive bubble movement (0% < 25% < 50% < 75%)
        assertTrue("Bubble must advance at 25%: $bubbleXs", bubbleXs[1] > bubbleXs[0] + 6f)
        assertTrue("Bubble must advance at 50%: $bubbleXs", bubbleXs[2] > bubbleXs[1] + 6f)
        assertTrue("Bubble must advance at 75%: $bubbleXs", bubbleXs[3] > bubbleXs[2] + 3f)
        // Settled Transactions position must sit well to the right of Home
        assertTrue("Bubble settled right of Home: $bubbleXs", bubbleXs[4] > bubbleXs[0] + 50f)

        // Assert rendered dock curved notch X moves right alongside bubble
        assertTrue("Dock notch curve must shift at 25%: $notchPixelCenterXs", notchPixelCenterXs[1] > notchPixelCenterXs[0] + 5f)
        assertTrue("Dock notch curve must shift at 50%: $notchPixelCenterXs", notchPixelCenterXs[2] > notchPixelCenterXs[1] + 5f)
        assertTrue("Dock notch curve must settle right: $notchPixelCenterXs", notchPixelCenterXs[4] > notchPixelCenterXs[0] + 40f)

        // Assert active icon elevation: Transactions icon rises >= 18dp while Home descends >= 18dp
        assertTrue(
            "Transactions icon must elevate mid-flight and settle >= 18dp higher (tops=$txIconTops)",
            (txIconTops[0] - txIconTops[4]) >= 18f * densityPx
        )
        assertTrue(
            "Home icon must descend >= 18dp back into dock (tops=$homeIconTops)",
            (homeIconTops[4] - homeIconTops[0]) >= 18f * densityPx
        )
        // Intermediate frame check on elevation itself
        assertTrue("Transactions icon mid-elevation at 25%: $txIconTops", txIconTops[1] < txIconTops[0])
        assertTrue("Home icon mid-descent at 25%: $homeIconTops", homeIconTops[1] > homeIconTops[0])
    }

    /**
     * Section 6 & 7: Cross-Camera glide and mid-flight interruption must continue from current position,
     * never jumping back to origin, and Camera must remain fixed & centered.
     */
    @Test
    fun scenario02_rapidInterruptedSwitch_continuesFromMidFlightPosition() {
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            compose.activity.setContent {
                MoneyLensTheme(darkTheme = false) {
                    var route by remember { mutableStateOf("home") }
                    Box(
                        modifier = Modifier
                            .width(390.dp)
                            .background(Color(0xFFFAF8F3))
                            .padding(top = 18.dp)
                    ) {
                        MoneyLensBottomBar(
                            currentRoute = route,
                            animationsEnabled = true,
                            onNavigate = { route = it.route }
                        )
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(120)
        val cameraBaselineX = tab("Camera").fetchSemanticsNode().boundsInRoot.center.x
        val startX = compose.onNodeWithTag("nav_active_bubble").fetchSemanticsNode().boundsInRoot.center.x

        // Start Home -> Tài khoản (far right)
        tab("Tài khoản").performClick()
        compose.mainClock.advanceTimeBy(220)
        val midFlightX = compose.onNodeWithTag("nav_active_bubble").fetchSemanticsNode().boundsInRoot.center.x
        assertTrue("Bubble must be mid-flight to the right of Home ($midFlightX > $startX)", midFlightX > startX + 30f)
        assertCameraFixed(cameraBaselineX)

        // Interrupt mid-flight back to Giao dịch
        tab("Giao dịch").performClick()
        compose.mainClock.advanceTimeBy(32)
        val postInterruptX = compose.onNodeWithTag("nav_active_bubble").fetchSemanticsNode().boundsInRoot.center.x
        // Spring preserves momentum cleanly rather than snapping back to startX or target
        assertTrue(
            "Interrupted animation must continue smoothly from mid-flight ($postInterruptX vs mid=$midFlightX, start=$startX)",
            abs(postInterruptX - midFlightX) < 150f && postInterruptX > startX + 20f
        )
        compose.mainClock.advanceTimeBy(180)
        val reversingX = compose.onNodeWithTag("nav_active_bubble").fetchSemanticsNode().boundsInRoot.center.x
        assertTrue("Bubble must reverse toward Giao dịch ($reversingX < $postInterruptX)", reversingX < postInterruptX)

        compose.mainClock.advanceTimeBy(600)
        assertOnlySelected("Giao dịch")
        assertCameraFixed(cameraBaselineX)
    }

    /**
     * Section 9 & 12: Production NavHost verification covering all 5 routes, back-stack single pop,
     * Camera permission denied/granted, Light/Dark/System themes, 360dp + 1.5f fontScale, and reduced-motion.
     */
    @Test
    fun scenario03_productionNavHost_routesPermissionsThemesResponsiveAndReducedMotion() {
        launchProductionNav(initialMode = AppearanceMode.LIGHT, cameraGranted = true)
        assertOnlySelected("Home")
        val cameraBaselineX = tab("Camera").fetchSemanticsNode().boundsInRoot.center.x

        // Navigate all 5 tabs & confirm single Role.Tab selected + fixed Camera
        listOf("Giao dịch", "Camera", "Thống kê", "Tài khoản", "Home").forEach { label ->
            tab(label).performClick()
            compose.waitForIdle()
            assertOnlySelected(label)
            assertCameraFixed(cameraBaselineX)
        }

        // Repeated taps on Giao dịch -> single KEYCODE_BACK pops back to Home (no duplicate stack entries)
        repeat(4) {
            tab("Giao dịch").performClick()
            compose.waitForIdle()
        }
        assertOnlySelected("Giao dịch")
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        assertOnlySelected("Home")

        // Camera permission denied -> PermissionScreen -> Để sau returns safely
        cameraGrantedOverride.value = false
        tab("Camera").performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Cho phép truy cập\nCamera?").fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("Để sau").performScrollTo().performClick()
        compose.waitForIdle()
        assertOnlySelected("Home")

        // Light -> Dark -> System switching while Thống kê active
        cameraGrantedOverride.value = true
        tab("Thống kê").performClick()
        compose.waitForIdle()
        runBlocking { appearanceSettingsRef?.select(AppearanceMode.DARK) }
        compose.waitForIdle()
        assertOnlySelected("Thống kê")
        assertCameraFixed(cameraBaselineX)
        runBlocking { appearanceSettingsRef?.select(AppearanceMode.SYSTEM) }
        compose.waitForIdle()
        assertOnlySelected("Thống kê")
        assertCameraFixed(cameraBaselineX)

        // 360dp narrow width + 1.5f fontScale + reduced motion (animationsEnabled = false)
        compose.runOnUiThread {
            compose.activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                    MoneyLensTheme(darkTheme = false) {
                        var route by remember { mutableStateOf("home") }
                        Column(modifier = Modifier.width(360.dp)) {
                            Text(route, modifier = Modifier.testTag("narrow360_route"))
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
            compose.onNodeWithTag("narrow360_route").assertTextEquals(expectedRoute)
            compose.onAllNodes(
                isSelected() and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
            ).assertCountEquals(1)
        }
        val tabBounds = targets.map { (label, _) -> tab(label).fetchSemanticsNode().boundsInRoot }
        for (i in 0 until tabBounds.lastIndex) {
            assertTrue("Tab $i must not overlap tab ${i + 1}", tabBounds[i].right <= tabBounds[i + 1].left + 1f)
        }
        val cameraBounds = tab("Camera").fetchSemanticsNode().boundsInRoot
        val cameraLabel = compose.onNodeWithText("Camera", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("Camera label must remain inside Camera bounds at 360dp/1.5x", cameraLabel.bottom <= cameraBounds.bottom + 1f)
    }

    /**
     * Section 11: Required Light Mode, Dark Mode, and Icon Family (Active vs Inactive) screenshots.
     */
    @Test
    fun qaCaptureScreenshotsAndIconShowcase() {
        launchProductionNav(initialMode = AppearanceMode.LIGHT, cameraGranted = true)
        assertOnlySelected("Home")
        captureScreen("01_light_home.png")

        tab("Giao dịch").performClick()
        assertOnlySelected("Giao dịch")
        captureScreen("02_light_transactions.png")

        tab("Camera").performClick()
        assertOnlySelected("Camera")
        captureScreen("03_light_camera.png")

        tab("Thống kê").performClick()
        assertOnlySelected("Thống kê")
        captureScreen("04_light_statistics.png")

        tab("Tài khoản").performClick()
        assertOnlySelected("Tài khoản")
        captureScreen("05_light_account.png")

        runBlocking { appearanceSettingsRef?.select(AppearanceMode.DARK) }
        compose.waitForIdle()

        tab("Home").performClick()
        assertOnlySelected("Home")
        captureScreen("06_dark_home.png")

        tab("Camera").performClick()
        assertOnlySelected("Camera")
        captureScreen("07_dark_camera.png")

        tab("Tài khoản").performClick()
        assertOnlySelected("Tài khoản")
        captureScreen("08_dark_account.png")

        // Render dedicated showcase of the 5 new custom icons (Active & Inactive states)
        compose.runOnUiThread {
            compose.activity.setContent {
                Column(
                    modifier = Modifier
                        .width(390.dp)
                        .background(Color(0xFF28292A))
                        .padding(24.dp)
                        .testTag("icon_showcase_root"),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("NAV-ANIM-02 Custom Icon Family", color = Color.White, fontSize = 14.sp)
                    Text("Active State (On Dusty Blue Bubble)", color = Color(0xFFBFC2C9), fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(46.dp).background(Color(0xFF829BB5), CircleShape), contentAlignment = Alignment.Center) {
                            HomeModernIcon(Color(0xFF182028), isSelected = true, animatorsEnabled = false)
                        }
                        Box(Modifier.size(46.dp).background(Color(0xFF829BB5), CircleShape), contentAlignment = Alignment.Center) {
                            ReceiptLedgerIcon(Color(0xFF182028), isSelected = true, animatorsEnabled = false)
                        }
                        Box(Modifier.size(46.dp).background(Color(0xFF829BB5), CircleShape), contentAlignment = Alignment.Center) {
                            CameraLensIcon(Color(0xFF182028), Color(0xFFD9AD91), lensScale = 1f, flashGlow = 1f)
                        }
                        Box(Modifier.size(46.dp).background(Color(0xFF829BB5), CircleShape), contentAlignment = Alignment.Center) {
                            BarsChartIcon(Color(0xFF182028), isSelected = true, animatorsEnabled = false)
                        }
                        Box(Modifier.size(46.dp).background(Color(0xFF829BB5), CircleShape), contentAlignment = Alignment.Center) {
                            AccountAvatarIcon(Color(0xFF182028), isSelected = true, animatorsEnabled = false)
                        }
                    }
                    Text("Inactive State (On Dock)", color = Color(0xFFBFC2C9), fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(38.dp), verticalAlignment = Alignment.CenterVertically) {
                        HomeModernIcon(Color(0xFFBFC2C9), isSelected = false, animatorsEnabled = false)
                        ReceiptLedgerIcon(Color(0xFFBFC2C9), isSelected = false, animatorsEnabled = false)
                        CameraLensIcon(Color(0xFF829BB5), Color(0xFFD9AD91), lensScale = 1f, flashGlow = 0f)
                        BarsChartIcon(Color(0xFFBFC2C9), isSelected = false, animatorsEnabled = false)
                        AccountAvatarIcon(Color(0xFFBFC2C9), isSelected = false, animatorsEnabled = false)
                    }
                }
            }
        }
        compose.waitForIdle()
        val iconBmp = compose.onNodeWithTag("icon_showcase_root").captureToImage().asAndroidBitmap()
        saveBitmap(iconBmp, "09_icon_family_active_inactive.png")
        iconBmp.recycle()
    }

    /**
     * Section 11: Live transition demo sequence for screenrecord:
     * Home -> Giao dịch -> Thống kê -> Tài khoản -> Home -> Camera -> Home
     */
    @Test
    fun qaRecordTransitionDemo() {
        launchProductionNav(initialMode = AppearanceMode.LIGHT, cameraGranted = true)
        assertOnlySelected("Home")
        Thread.sleep(950)

        tab("Giao dịch").performClick()
        compose.waitForIdle()
        Thread.sleep(950)

        tab("Thống kê").performClick()
        compose.waitForIdle()
        Thread.sleep(950)

        tab("Tài khoản").performClick()
        compose.waitForIdle()
        Thread.sleep(950)

        tab("Home").performClick()
        compose.waitForIdle()
        Thread.sleep(950)

        tab("Camera").performClick()
        compose.waitForIdle()
        Thread.sleep(950)

        tab("Home").performClick()
        compose.waitForIdle()
        Thread.sleep(950)
    }
}
