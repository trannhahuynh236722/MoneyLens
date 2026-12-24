package com.moneylens.app.buddy

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.buddy.ui.BuddyPlacementDiagnostics
import com.moneylens.app.buddy.ui.GlobalBuddyLayout
import com.moneylens.app.navigation.MoneyLensNavHost
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Buddy06WelcomeTourTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun welcomesOnceAndRealHomeTargetsCanBeReplayed() {
        ui.mainClock.autoAdvance = false
        val prefs = BuddyPreferencesStore.getInstance(ui.activity)
        val original = prefs.state.value
        val controller = BuddyRuntimeHolder.getInstance(ui.activity).homeController
        val simulatedSuccess = mutableStateOf(false)
        val pending = mutableStateOf(false)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val dir = File(ui.activity.getExternalFilesDir(null), "qa/buddy-engine-06").apply { mkdirs() }

        fun advance(ms: Long = 700) {
            repeat((ms / 50).toInt()) {
                ui.mainClock.advanceTimeBy(50)
                Thread.sleep(30)
            }
        }
        fun await(description: String, predicate: () -> Boolean) {
            repeat(160) {
                if (predicate()) return
                advance(50)
            }
            fail("Missing $description on ${BuddyPlacementDiagnostics.route}, clip=${controller.state.value.clipId}")
        }
        fun evidence(name: String) {
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            File(dir, "$name.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        prefs.setEnabled(true)
        prefs.setTourCompleted(false)
        try {
            ui.setContent {
                MoneyLensTheme {
                    if (simulatedSuccess.value) {
                        GlobalBuddyLayout(
                            "home", Modifier.fillMaxSize(), welcomePending = pending.value,
                            onWelcomeConsumed = { pending.value = false }
                        ) {}
                    } else {
                        MoneyLensNavHost(startDestination = "login")
                    }
                }
            }
            await("login wave") { controller.state.value.clipId == "greeting_wave" }
            ui.onAllNodesWithContentDescription("MoneyLens Buddy").assertCountEquals(1)
            val guide = ui.onNodeWithContentDescription("MoneyLens Buddy").fetchSemanticsNode().boundsInRoot
            val submit = ui.onNodeWithTag("auth_login_submit").fetchSemanticsNode().boundsInRoot
            assertTrue(guide.top >= submit.bottom)
            advance(250)
            evidence("01-login-wave")
            await("Idle after greeting") { controller.state.value.clipId == "idle" }
            ui.onNodeWithTag("auth_login_email").performClick().performTextInput("qa@example.invalid")
            advance()
            assertNotEquals("greeting_wave", controller.state.value.clipId)
            assertNotEquals("jump_happy", controller.state.value.clipId)
            ui.runOnIdle {
                val window = ui.activity.window
                androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                    .hide(androidx.core.view.WindowInsetsCompat.Type.ime())
            }
            advance()
            ui.onNodeWithText("Tiếp tục sử dụng cục bộ").performScrollTo().performClick()
            advance()
            assertNotEquals("jump_happy", controller.state.value.clipId)

            ui.onNodeWithTag("buddy-tour-target-CAMERA").assertIsDisplayed()
            evidence("02-camera-tour")
            ui.onNodeWithText("Tiếp tục").performClick()
            advance()
            ui.onNodeWithTag("buddy-tour-target-ADD").assertIsDisplayed()
            ui.onNodeWithText("Tiếp tục").performClick()
            advance()
            ui.onNodeWithTag("buddy-tour-target-MENU").assertIsDisplayed()
            evidence("03-menu-tour")
            ui.onNodeWithText("Hoàn tất").performClick()
            advance()
            assertTrue(prefs.state.value.tourCompleted)
            ui.onNodeWithTag("buddy-tour").assertDoesNotExist()

            ui.onNodeWithContentDescription("Tài khoản").performClick()
            advance()
            val replay = ui.onNodeWithText("Xem lại hướng dẫn Buddy")
            repeat(6) {
                if (!replay.isDisplayed()) {
                    ui.onRoot().performTouchInput {
                        swipeUp(startY = height * 0.7f, endY = height * 0.3f)
                    }
                    advance()
                }
            }
            replay.assertIsDisplayed().performClick()
            advance()
            ui.onNodeWithTag("buddy-tour-target-CAMERA").assertIsDisplayed()
            ui.onNodeWithText("Bỏ qua").performClick()
            advance()
            assertTrue(prefs.state.value.tourCompleted)
            ui.onNodeWithTag("buddy-tour").assertDoesNotExist()

            ui.runOnIdle { pending.value = true; simulatedSuccess.value = true }
            await("authenticated reaction") { controller.state.value.clipId == "jump_happy" }
            assertFalse(pending.value)
            await("Idle after authenticated reaction") { controller.state.value.clipId == "idle" }
        } finally {
            prefs.setTourCompleted(original.tourCompleted)
            prefs.setEnabled(original.enabled)
        }
    }
}
