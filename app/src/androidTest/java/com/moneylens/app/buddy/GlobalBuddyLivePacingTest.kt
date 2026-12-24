package com.moneylens.app.buddy

import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.navigation.MoneyLensNavHost
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** No Compose test rule/clock: real Choreographer and real Window frame metrics. */
@RunWith(AndroidJUnit4::class)
class GlobalBuddyLivePacingTest {
    private fun clickTab(node: AccessibilityNodeInfo?, label: String): Boolean {
        if (node == null) return false
        if (node.contentDescription?.toString() == label) {
            val bounds = android.graphics.Rect()
            node.getBoundsInScreen(bounds)
            if (!bounds.isEmpty) {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val now = android.os.SystemClock.uptimeMillis()
                val down = android.view.MotionEvent.obtain(now,now,android.view.MotionEvent.ACTION_DOWN,
                    bounds.exactCenterX(),bounds.exactCenterY(),0)
                val up = android.view.MotionEvent.obtain(now,now+30,android.view.MotionEvent.ACTION_UP,
                    bounds.exactCenterX(),bounds.exactCenterY(),0)
                instrumentation.sendPointerSync(down)
                instrumentation.sendPointerSync(up)
                down.recycle(); up.recycle()
                return true
            }
        }
        for (index in 0 until node.childCount) if (clickTab(node.getChild(index),label)) return true
        return false
    }
    @Test fun measureRealClockNavigationForThirtySeconds() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val durations = CopyOnWriteArrayList<Double>()
        val vsync = CopyOnWriteArrayList<Long>()
        val before = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
        var droppedReports = 0
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
            durations.add(metrics.getMetric(FrameMetrics.TOTAL_DURATION)/1_000_000.0)
            droppedReports += dropped
        }
        val started = System.nanoTime()
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(t: Long) {
                vsync.add(t)
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                BuddyPreferencesStore.getInstance(activity).setEnabled(true)
                activity.setContent { MoneyLensTheme { MoneyLensNavHost(startDestination = "home") } }
                activity.window.addOnFrameMetricsAvailableListener(listener,Handler(Looper.getMainLooper()))
                Choreographer.getInstance().postFrameCallback(callback)
            }
            try {
                Thread.sleep(3000)
                val holder = BuddyRuntimeHolder.getInstance(instrumentation.targetContext)
                val originalRepo = holder.repository
                val originalController = holder.homeController
                repeat(10) { index ->
                    val tab = listOf("Home","Giao dịch","Thống kê","Tài khoản")[index % 4]
                    var clicked = false
                    repeat(20) {
                        if (!clicked) {
                            clicked = automation.windows.any { window -> clickTab(window.root,tab) }
                            if (!clicked) Thread.sleep(500)
                        }
                    }
                    assertTrue("Missing real navigation tab $tab",clicked)
                    Thread.sleep(3000)
                    assertEquals("Tab did not navigate: $tab",
                        listOf("home","transactions","analytics","profile")[index % 4],
                        com.moneylens.app.buddy.ui.BuddyPlacementDiagnostics.route)
                    assertSame(originalRepo,holder.repository)
                    assertSame(originalController,holder.homeController)
                }
                val measurementSeconds = (System.nanoTime()-started)/1_000_000_000.0
                scenario.onActivity {
                    it.window.removeOnFrameMetricsAvailableListener(listener)
                    Choreographer.getInstance().removeFrameCallback(callback)
                }
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
                Thread.sleep(300)
                assertTrue(holder.homeController.state.value.isPaused)
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                val after = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
                val cache = holder.repository.stats()
                assertTrue(cache.usedBytes <= cache.maxBytes)
                val sorted = durations.sorted()
                assertTrue("No Window render metrics",sorted.isNotEmpty())
                val report = """clock=REAL_ACTIVITY_CLOCK_NO_COMPOSE_TEST_RULE
lifecyclePauseResume=PASS
elapsedSeconds=$measurementSeconds
renderedFrameReports=${sorted.size}
renderTotalDurationP95Ms=${sorted[(sorted.size*.95).toInt().coerceAtMost(sorted.lastIndex)]}
renderTotalDurationMaxMs=${sorted.last()}
renderTotalDurationOver33ms=${sorted.count { it > 33.3 }}
droppedMetricReports=$droppedReports
vsyncCallbacks=${vsync.size} (NOT sprite/render FPS)
spriteConfiguredFps=${holder.homeController.state.value.fps}
cache=$cache
totalPssBeforeKiB=${before.totalPss}
totalPssAfterKiB=${after.totalPss}
repositoryIdentity=${System.identityHashCode(holder.repository)}
controllerIdentity=${System.identityHashCode(holder.homeController)}
"""
                val directory = File(instrumentation.targetContext.getExternalFilesDir(null),"qa/buddy-engine-02b").apply { mkdirs() }
                File(directory,"real-clock-metrics.txt").writeText(report)
                println(report)
            } finally {
                scenario.onActivity {
                    runCatching { it.window.removeOnFrameMetricsAvailableListener(listener) }
                    Choreographer.getInstance().removeFrameCallback(callback)
                }
            }
        }
    }
}
