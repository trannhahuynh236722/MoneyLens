package com.moneylens.app.buddy

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.moneylens.app.buddy.ui.BuddyPlacementDiagnostics
import com.moneylens.app.buddy.ui.BuddyTaskScreen
import com.moneylens.app.buddy.ui.BuddyTaskScope
import com.moneylens.app.buddy.ui.GlobalBuddyLayout
import com.moneylens.app.buddy.ui.rememberBuddyTask
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Buddy05FunctionalTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun simulatedWorkflowUsesOneHostAndReservedGuide() {
        ui.mainClock.autoAdvance = false
        val prefs = BuddyPreferencesStore.getInstance(ui.activity)
        val enabled = prefs.state.value.enabled
        val controller = BuddyRuntimeHolder.getInstance(ui.activity).homeController
        val route = mutableStateOf("camera")
        val phase = mutableStateOf<BuddyTaskPhase?>(null)
        val caption = mutableStateOf("Camera • QA giả lập")
        var scope: BuddyTaskScope? = null
        val dir = File(ui.activity.getExternalFilesDir(null), "qa/buddy-engine-05").apply { mkdirs() }
        val start = File(dir, "start").also { it.delete() }
        val ready = File(dir, "ready").also { it.delete() }
        val buddy = hasContentDescription("MoneyLens Buddy")

        fun play(milliseconds: Int) {
            repeat(milliseconds / 50) {
                ui.mainClock.advanceTimeBy(50)
                Thread.sleep(50)
            }
        }
        fun await(label: String, predicate: () -> Boolean) {
            repeat(120) {
                if (predicate()) return
                play(50)
            }
            fail("Timed out waiting for $label (clip=${controller.state.value.clipId}, reason=${BuddyPlacementDiagnostics.hiddenReason})")
        }
        fun awaitClip(clip: String) = await(clip) { controller.state.value.clipId == clip }
        fun show(newRoute: String, newPhase: BuddyTaskPhase?, label: String, clip: String) {
            ui.runOnIdle {
                route.value = newRoute
                phase.value = newPhase
                caption.value = label
            }
            awaitClip(clip)
        }

        prefs.setEnabled(true)
        try {
            ui.setContent {
                MoneyLensTheme {
                    GlobalBuddyLayout(route.value, Modifier.fillMaxSize()) {
                        val task = rememberBuddyTask(requireNotNull(BuddyTaskScreen.forRoute(route.value)))
                        val taskPhase = phase.value
                        SideEffect {
                            scope = task
                            task?.show(taskPhase)
                        }
                        Surface(Modifier.fillMaxSize().testTag("qa-content")) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text("Buddy ENGINE-05")
                                Text(caption.value)
                            }
                        }
                    }
                }
            }
            await("guide") { BuddyPlacementDiagnostics.visible }
            ui.onAllNodes(buddy).assertCountEquals(1)
            assertEquals("GUIDE", BuddyPlacementDiagnostics.mode)
            val content = ui.onNodeWithTag("qa-content").fetchSemanticsNode().boundsInRoot
            val mascot = ui.onNode(buddy).fetchSemanticsNode().boundsInRoot
            assertTrue("Buddy must be below all camera content", mascot.top >= content.bottom)
            ready.writeText("ready")
            if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("recordDemo") == "true") {
                val deadline = android.os.SystemClock.elapsedRealtime() + 90_000
                while (!start.isFile && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(100)
                assertTrue("Recorder did not send start marker", start.isFile)
            }
            show("camera", BuddyTaskPhase.RECEIPT_SCAN, "SmartSnap • Đang quét", "receipt_scan_steady")
            play(1700)
            ui.runOnIdle { controller.dispatch(BuddyEvent.MenuOpen) }
            assertFalse(controller.state.value.isMenuOpen)
            show("receipt_review", BuddyTaskPhase.THINKING, "SmartSnap • Đang suy nghĩ", "thinking")
            play(1700)
            show("receipt_review", BuddyTaskPhase.ERROR, "SmartSnap • Lỗi giả lập", "error")
            awaitClip("idle")
            show("transaction_add", BuddyTaskPhase.PROCESSING, "Giao dịch • Đang lưu", "processing")
            await("visible Buddy") { BuddyPlacementDiagnostics.visible }
            ui.onAllNodes(buddy).assertCountEquals(1)
            play(1700)
            ui.runOnIdle {
                caption.value = "Giao dịch • Đã lưu (giả lập)"
                scope?.saved("qa:1")
                val generation = controller.state.value.playbackGeneration
                assertEquals("jump_happy", controller.state.value.clipId)
                scope?.saved("qa:1")
                assertEquals(generation, controller.state.value.playbackGeneration)
            }
            awaitClip("idle")
            show("analytics", BuddyTaskPhase.THINKING, "Thống kê • Đang tải", "thinking")
            await("visible Buddy") { BuddyPlacementDiagnostics.visible }
            ui.onAllNodes(buddy).assertCountEquals(1)
            play(1700)
            show("analytics", null, "Thống kê • Đã tải", "idle")
            assertEquals(1, BuddyPlacementDiagnostics.activeHosts)
            play(1000)
        } finally {
            prefs.setEnabled(enabled)
        }
    }
}
