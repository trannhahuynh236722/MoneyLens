package com.moneylens.app.buddy

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.navigation.MoneyLensNavHost
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Buddy07AssistantTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun radialRoutesStayOfflineAndPreserveVoicePreference() {
        ui.mainClock.autoAdvance = false
        val prefs = BuddyPreferencesStore.getInstance(ui.activity)
        val original = prefs.state.value
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val evidenceDir = File(ui.activity.getExternalFilesDir(null), "qa/buddy-engine-07").apply { mkdirs() }

        fun advance(milliseconds: Int = 750) {
            repeat(milliseconds / 50) {
                ui.mainClock.advanceTimeBy(50)
                Thread.sleep(30)
            }
        }
        fun open(action: BuddyQuickAction) {
            ui.onNodeWithContentDescription("MoneyLens Buddy").assertIsDisplayed()
                .performTouchInput { longClick() }
            advance()
            ui.onNodeWithTag("buddy-action-${action.name}").assertIsEnabled().performClick()
            advance()
            ui.onNodeWithText(action.label).assertIsDisplayed()
            ui.onNodeWithText("Xử lý trên máy").assertIsDisplayed()
        }
        fun back() {
            ui.onNodeWithTag("buddy-assistant-back").performClick()
            advance()
        }
        fun screenshot(name: String) {
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            File(evidenceDir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }

        prefs.setEnabled(true)
        prefs.setTourCompleted(true)
        prefs.setVoiceEnabled(false)
        try {
            ui.setContent { MoneyLensTheme { MoneyLensNavHost(startDestination = "home") } }
            advance(1200)
            open(BuddyQuickAction.CHAT_AI)
            ui.onNodeWithText("Buddy đang chờ bạn").assertIsDisplayed()
            ui.onNodeWithText("Tháng này tôi đã chi bao nhiêu?").assertIsDisplayed()
            advance(300)
            screenshot("01-chat-ai")
            back()

            ui.onNodeWithContentDescription("Tài khoản").performClick()
            advance()
            val voice = ui.onNodeWithTag("buddy-voice-toggle")
            repeat(6) {
                if (!voice.isDisplayed()) {
                    ui.onRoot().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.3f) }
                    advance()
                }
            }
            voice.assertIsOff().performClick()
            advance()
            voice.assertIsOn()
            assertTrue(prefs.state.value.voiceEnabled)
            open(BuddyQuickAction.CHAT_AI)
            ui.onNodeWithText("Mục tiêu tiết kiệm còn thiếu bao nhiêu?").assertIsDisplayed()
            assertTrue(prefs.state.value.voiceEnabled)
            back()
        } finally {
            prefs.setVoiceEnabled(original.voiceEnabled)
            prefs.setTourCompleted(original.tourCompleted)
            prefs.setEnabled(original.enabled)
        }
    }
}
