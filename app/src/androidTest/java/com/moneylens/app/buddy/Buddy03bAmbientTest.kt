package com.moneylens.app.buddy

import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
class Buddy03bAmbientTest {
    @Test fun realHomeReachesSleepAndWakesOnTap() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val prefs = BuddyPreferencesStore.getInstance(context)
        val previous = prefs.state.value
        val controller = BuddyRuntimeHolder.getInstance(context).homeController
        val directory = File(context.getExternalFilesDir(null),"qa/buddy-engine-03b").apply { mkdirs() }
        val marker = File(directory,"start")
        val observations = mutableListOf<String>()
        fun await(label: String, timeout: Long, condition: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis()+timeout
            while (!condition() && SystemClock.uptimeMillis()<deadline) Thread.sleep(25)
            assertTrue(label,condition())
        }
        try {
            prefs.setEnabled(true)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity {
                    it.setContent { MoneyLensTheme { MoneyLensNavHost(startDestination = "home") } }
                }
                await("Buddy visible on HOME", 10000) { BuddyPlacementDiagnostics.visible }
                val initial = checkNotNull(BuddyPlacementDiagnostics.buddy)
                marker.delete()
                File(directory,"ready").writeText("HOME ready")
                if (InstrumentationRegistry.getArguments().getString("recordDemo") == "true") {
                    await("Record started",180000) { marker.exists() }
                }
                scenario.onActivity { controller.dispatch(BuddyEvent.WakeFromAmbient) }
                val started = SystemClock.uptimeMillis()
                for ((clip, limit) in listOf("drowsy" to 40000L,"yawn" to 5000L,"relax_loop" to 40000L,"sleep_loop" to 80000L)) {
                    await(clip, limit) { controller.state.value.clipId == clip }
                    assertEquals(initial,BuddyPlacementDiagnostics.buddy)
                    observations.add(clip+" "+(SystemClock.uptimeMillis()-started)+" ms")
                }
                Thread.sleep(1800)
                val down = SystemClock.uptimeMillis()
                for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
                    val e = MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,initial.center.x,initial.center.y,0)
                    try { instrumentation.sendPointerSync(e) } finally { e.recycle() }
                    Thread.sleep(35)
                }
                for(clip in listOf("wake_up","stretch","return_idle","tap_reaction","idle")) {
                    await(clip,6000) { controller.state.value.clipId == clip }
                    assertEquals(initial,BuddyPlacementDiagnostics.buddy)
                    assertEquals(1f,controller.state.value.fadeAlpha,0f)
                    observations.add(clip+" "+(SystemClock.uptimeMillis()-started)+" ms")
                }
                File(directory,"results.txt").writeText(observations.joinToString("\n"))
                Thread.sleep(2500)
            }
        } finally { prefs.setEnabled(previous.enabled) }
    }
}
