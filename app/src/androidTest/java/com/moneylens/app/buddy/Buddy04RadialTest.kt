package com.moneylens.app.buddy

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.buddy.ui.BuddyPlacementDiagnostics
import com.moneylens.app.navigation.MoneyLensNavHost
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Buddy04RadialTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun opensOnHomeDismissesAndNavigatesWithoutScanning() {
        ui.mainClock.autoAdvance = false
        val prefs = BuddyPreferencesStore.getInstance(ui.activity)
        val original = prefs.state.value
        val controller = BuddyRuntimeHolder.getInstance(ui.activity).homeController
        val menu = ui.onNodeWithTag("buddy-radial-menu")
        fun settle() { ui.mainClock.advanceTimeBy(900); Thread.sleep(250); ui.mainClock.advanceTimeBy(100) }
        fun open() {
            ui.onNodeWithContentDescription("MoneyLens Buddy").performTouchInput { longClick() }
            settle()
            menu.assertIsDisplayed()
            ui.onNodeWithTag("buddy-action-CHAT_AI").assertIsEnabled()
            ui.onNodeWithTag("buddy-action-QUICK_TRANSLATE").assertIsEnabled()
        }
        prefs.setEnabled(true)
        try {
            ui.setContent { MoneyLensTheme { MoneyLensNavHost(startDestination = "home") } }
            settle()
            open()
            assertTrue(controller.state.value.clipId in listOf("menu_enter","menu_hold"))
            assertFalse(controller.state.value.clipId == "tap_reaction")
            val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            val dir = File(ui.activity.getExternalFilesDir(null),"qa/buddy-engine-04").apply { mkdirs() }
            File(dir,"home-radial.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()

            ui.onNodeWithTag("buddy-menu-outside").performTouchInput { click(Offset(5f,5f)) }
            settle(); menu.assertDoesNotExist()
            open()
            ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
            settle(); menu.assertDoesNotExist()

            open()
            ui.onNodeWithTag("buddy-action-ADD_TRANSACTION").performClick()
            settle()
            assertTrue(BuddyPlacementDiagnostics.route.orEmpty().startsWith("transaction_add"))
            ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
            settle()

            open()
            ui.onNodeWithTag("buddy-action-SCAN_RECEIPT").performClick()
            settle()
            assertTrue(BuddyPlacementDiagnostics.route in listOf("camera","permission/camera"))
            menu.assertDoesNotExist()
        } finally { prefs.setEnabled(original.enabled) }
    }
}
