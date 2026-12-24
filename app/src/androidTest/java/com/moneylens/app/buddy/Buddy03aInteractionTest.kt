package com.moneylens.app.buddy

import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.buddy.ui.BuddyPlacementDiagnostics
import com.moneylens.app.navigation.MoneyLensNavHost
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Buddy03aInteractionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun reactsToRealTouchOnHome() {
        val context = instrumentation.targetContext
        val prefs = BuddyPreferencesStore.getInstance(context)
        val old = prefs.state.value
        val controller = BuddyRuntimeHolder.getInstance(context).homeController
        val directory = File(context.getExternalFilesDir(null), "qa/buddy-engine-03a").apply { mkdirs() }
        val start = File(directory, "start")
        val results = mutableListOf<String>()

        fun await(label: String, condition: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + 4000
            while (!condition() && SystemClock.uptimeMillis() < deadline) Thread.sleep(15)
            assertTrue(label, condition())
        }

        fun point(x: Float,y: Float): Offset {
            val bounds = requireNotNull(BuddyPlacementDiagnostics.buddy)
            return Offset(bounds.left + x*bounds.width,bounds.top + y*bounds.height)
        }

        fun motion(action: Int, point: Offset, down: Long) {
            val e = MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,point.x,point.y,0)
            try { instrumentation.sendPointerSync(e) } finally { e.recycle() }
        }

        fun touch(x: Float, y: Float, hold: Long = 35) {
            val p = point(x,y)
            val down = SystemClock.uptimeMillis()
            motion(MotionEvent.ACTION_DOWN,p,down)
            Thread.sleep(hold)
            motion(MotionEvent.ACTION_UP,p,down)
        }

        fun verify(clip: String) {
            await(clip) { controller.state.value.clipId == clip }
            assertEquals(1f,controller.state.value.fadeAlpha,0f)
            assertTrue(controller.state.value.activeFx.isEmpty())
            await("return to idle from "+clip) { controller.state.value.clipId == "idle" }
            results.add(clip+" PASS")
            Thread.sleep(350)
        }

        try {
            prefs.setEnabled(true)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent { MoneyLensTheme { MoneyLensNavHost(startDestination = "home") } }
                }
                await("HOME Buddy visible") { BuddyPlacementDiagnostics.visible }
                start.delete()
                File(directory,"ready").writeText("HOME visible")
                if (InstrumentationRegistry.getArguments().getString("recordDemo") == "true") {
                    val deadline = SystemClock.uptimeMillis()+180000
                    while(!start.exists() && SystemClock.uptimeMillis()<deadline) Thread.sleep(100)
                    assertTrue("Recording marker missing",start.exists())
                }

                touch(.5f,.65f); verify("tap_reaction")
                touch(.18f,.50f); verify("curious_left")
                touch(.82f,.50f); verify("curious_right")
                // Long press is now covered by the radial menu acceptance test.
                touch(.5f,.60f); touch(.5f,.60f); verify("jump_happy")

                val beforePet = prefs.state.value
                val head = point(.4f,.34f)
                val end = point(.66f,.34f)
                var down = SystemClock.uptimeMillis()
                motion(MotionEvent.ACTION_DOWN,head,down)
                Thread.sleep(40)
                motion(MotionEvent.ACTION_MOVE,end,down)
                await("pet loop reached") { controller.state.value.clipId == "pet_loop" }
                motion(MotionEvent.ACTION_UP,end,down)
                verify("pet_exit")
                assertEquals(beforePet,prefs.state.value)

                val body = point(.5f,.77f)
                down = SystemClock.uptimeMillis()
                motion(MotionEvent.ACTION_DOWN,body,down)
                for (i in 1..8) {
                    Thread.sleep(25)
                    motion(MotionEvent.ACTION_MOVE,body-Offset(i*18f,0f),down)
                }
                motion(MotionEvent.ACTION_UP,body-Offset(144f,0f),down)
                await("drag saved") { prefs.state.value.xFraction != beforePet.xFraction }
                await("safe placement after drag") {
                    val bounds = BuddyPlacementDiagnostics.buddy
                    bounds != null && BuddyPlacementDiagnostics.obstacles.none { it.overlaps(bounds) }
                }
                results.add("drag and saved safe placement PASS")
                File(directory,"interaction-results.txt").writeText(results.joinToString("\n"))
                Thread.sleep(3500)
            }
        } finally {
            prefs.setPositionFraction(old.xFraction,old.yFraction)
            prefs.setEnabled(old.enabled)
        }
    }
}
