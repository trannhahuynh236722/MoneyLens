package com.moneylens.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.navigation.MoneyLensDestination
import com.moneylens.app.ui.components.MoneyLensBottomBar
import com.moneylens.app.ui.theme.MoneyLensTheme
import org.junit.Rule
import org.junit.Test
import java.io.File

class BottomNavigationUiAuditTest {
    @get:Rule val compose = createComposeRule()

    private fun verify(dark: Boolean, largeText: Boolean = false) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, if (largeText) 1.5f else 1f)) {
                MoneyLensTheme(dark) {
                    var route by remember { mutableStateOf("home") }
                    Column(Modifier.fillMaxWidth()) {
                        Text(route, Modifier.testTag("route"))
                        MoneyLensBottomBar(route) { route = it.route }
                    }
                }
            }
        }
        val tabs = listOf("Home" to "home", "Giao dịch" to "transactions", "Camera" to "camera",
            "Thống kê" to "analytics", "Tài khoản" to "profile")
        tabs.forEach { (label, route) ->
            compose.onNodeWithContentDescription(label).assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithTag("route").assertTextEquals(route)
            compose.onAllNodes(isSelected()).assertCountEquals(1)
        }
        val camera = compose.onNodeWithContentDescription("Camera").fetchSemanticsNode().boundsInRoot
        val label = compose.onNodeWithText("Camera", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue("Camera label must remain inside tab", label.bottom <= camera.bottom + 1)
        compose.waitForIdle()
        val device = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
        val shot = device.takeScreenshot()
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "ui-final").apply { mkdirs() }
        File(dir, "bottom-nav-${if (dark) "dark" else "light"}${if (largeText) "-large" else ""}.png")
            .outputStream().use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        shot.recycle()
    }
    @Test fun lightTabsAndCameraLabel() = verify(false)
    @Test fun darkTabsAndCameraLabel() = verify(true)
    @Test fun enlargedTextDoesNotClipCameraLabel() = verify(false, true)
}
