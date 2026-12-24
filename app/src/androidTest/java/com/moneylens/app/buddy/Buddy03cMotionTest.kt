package com.moneylens.app.buddy

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.buddy.ui.BuddyPlacementDiagnostics as Placement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import com.moneylens.app.buddy.ui.GlobalBuddyLayout
import com.moneylens.app.buddy.ui.buddyAvoid
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Buddy03cMotionTest {
    @Test fun dockWalkTurnRunStopAndJump() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val prefs = BuddyPreferencesStore.getInstance(context)
        val old = prefs.state.value
        val holder = BuddyRuntimeHolder.getInstance(context)
        val controller = holder.homeController
        val directory = File(context.getExternalFilesDir(null),"qa/buddy-engine-03c").apply { mkdirs() }
        val start = File(directory,"start")
        val observations = mutableListOf<String>()

        fun await(label: String, timeout: Long = 6500L, test: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis()+timeout
            while (!test() && SystemClock.uptimeMillis()<deadline) Thread.sleep(12)
            assertTrue(label,test())
        }
        fun node(parent: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (parent == null) return null
            if (parent.contentDescription?.toString() == "MoneyLens Buddy") return parent
            for (i in 0 until parent.childCount) node(parent.getChild(i))?.let { return it }
            return null
        }
        fun action(label: String) {
            val n = automation.windows.firstNotNullOfOrNull { node(it.root) } ?: error("Buddy node missing")
            val a = n.actionList.firstOrNull { it.label?.toString() == label } ?: error("Missing action "+label)
            assertTrue(n.performAction(a.id))
        }
        fun pose(clip: String, timeout: Long = 6500L) {
            await(clip,timeout) { controller.state.value.clipId == clip }
            observations.add(clip+" at "+controller.state.value.dockTravelWidths)
            File(directory,"motion.txt").writeText(observations.joinToString("\n"))
        }
        fun idle() {
            await("Idle at Master") { controller.state.value.clipId == "idle" && controller.state.value.frameId == holder.catalog.masterFrameId }
        }
        try {
            prefs.setEnabled(true)
            prefs.setPositionFraction(.9f,.76f)
            val saved = prefs.state.value
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    controller.dispatch(BuddyEvent.AmbientInputChanged(true))
                    activity.setContent { MoneyLensTheme {
                        GlobalBuddyLayout("analytics",Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize().buddyAvoid()) { Text("MoneyLens Buddy · Dock QA") }
                        }
                    } }
                }
                await("Buddy dock",12000) { Placement.visible && Placement.mode == "DOCKED" }
                val anchor = requireNotNull(Placement.buddy)
                start.delete()
                File(directory,"ready").writeText("Buddy dock ready")
                if (InstrumentationRegistry.getArguments().getString("recordDemo") == "true")
                    await("Recording marker",180000) { start.exists() }
                scenario.onActivity {
                    controller.dispatch(BuddyEvent.AmbientInputChanged(true))
                    controller.dispatch(BuddyEvent.AmbientInputChanged(false))
                }
                pose("walk_loop_left",14000)
                pose("walk_stop_left")
                idle()
                val left = controller.state.value.dockTravelWidths
                assertTrue(left < 0f)
                action("Đi phải")
                pose("walk_loop_right"); idle()
                assertTrue(controller.state.value.dockTravelWidths > left)
                action("Chạy trái")
                pose("run_loop_left")
                action("Dừng")
                pose("run_stop_left"); idle()
                val travelled = controller.state.value.dockTravelWidths
                val actual = anchor.translate(androidx.compose.ui.geometry.Offset(travelled * anchor.width,0f))
                assertTrue(actual.left >= Placement.viewport.left && actual.right <= Placement.viewport.right)
                assertTrue(actual.top >= Placement.contentViewport.bottom)
                val target = actual.center
                val down = SystemClock.uptimeMillis()
                for (tap in 0..1) for (kind in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(down,SystemClock.uptimeMillis(),kind,target.x,target.y,0)
                    try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
                    Thread.sleep(32)
                }
                pose("jump_happy"); idle()
                assertEquals(travelled,controller.state.value.dockTravelWidths,.001f)
                assertEquals(saved,prefs.state.value)
                Thread.sleep(2000)
            }
        } finally {
            prefs.setPositionFraction(old.xFraction,old.yFraction)
            prefs.setEnabled(old.enabled)
        }
    }
}
