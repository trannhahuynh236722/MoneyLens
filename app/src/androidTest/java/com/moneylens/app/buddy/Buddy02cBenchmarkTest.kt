package com.moneylens.app.buddy

import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.buddy.ui.BuddyPlacementDiagnostics as D
import com.moneylens.app.navigation.MoneyLensNavHost
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Buddy02cBenchmarkTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val labels = listOf("Home","Giao dịch","Thống kê","Tài khoản")
    private val routes = listOf("home","transactions","analytics","profile")
    private fun click(node: AccessibilityNodeInfo?, label: String): Boolean {
        if (node == null) return false
        if (node.contentDescription?.toString() == label) {
            val b = android.graphics.Rect().also { node.getBoundsInScreen(it) }
            if (!b.isEmpty) {
                val now = android.os.SystemClock.uptimeMillis()
                for (action in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)) {
                    val event = android.view.MotionEvent.obtain(now,android.os.SystemClock.uptimeMillis(),action,b.exactCenterX(),b.exactCenterY(),0)
                    instrumentation.sendPointerSync(event); event.recycle()
                }
                return true
            }
        }
        for (i in 0 until node.childCount) if(click(node.getChild(i),label)) return true
        return false
    }
    private fun tab(index: Int) {
        val automation = instrumentation.uiAutomation
        var found = false
        repeat(10) {
            if (!found) {
                found = automation.windows.any { click(it.root,labels[index]) }
                if (!found) Thread.sleep(300)
            }
        }
        assertTrue("Missing tab "+labels[index],found)
    }
    private fun memory() = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss
    private fun directory() = File(instrumentation.targetContext.getExternalFilesDir(null),"qa/buddy-engine-02c").apply { mkdirs() }
    private fun configure() {
        val a = instrumentation.uiAutomation
        a.serviceInfo = a.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
    }
    @Test fun pairedThirtySecondBenchmarksWithoutRecording() {
        configure()
        val rows = JSONArray()
        val holder = BuddyRuntimeHolder.getInstance(instrumentation.targetContext)
        val prefs = BuddyPreferencesStore.getInstance(instrumentation.targetContext)
        val old = prefs.state.value
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MoneyLensTheme { MoneyLensNavHost(startDestination="home") } } }
                Thread.sleep(3000)
                for (navigate in listOf(false,true)) for (enabled in listOf(true,false)) {
                    scenario.onActivity { prefs.setEnabled(enabled) }
                    tab(0)
                    Thread.sleep(10000)
                    assertEquals(enabled,D.visible)
                    val frames = CopyOnWriteArrayList<Double>()
                    var dropped = 0
                    val listener = Window.OnFrameMetricsAvailableListener { _, metrics, lost ->
                        frames.add(metrics.getMetric(FrameMetrics.TOTAL_DURATION)/1_000_000.0); dropped += lost
                    }
                    val beforePss = memory()
                    val compositions = D.hostCompositions
                    val calculations = D.placementCalculations
                    val updates = D.obstacleUpdates?.invoke() ?: 0L
                    scenario.onActivity { it.window.addOnFrameMetricsAvailableListener(listener,Handler(Looper.getMainLooper())) }
                    val start = System.nanoTime()
                    try {
                        if(navigate) repeat(10) { step ->
                            tab(step % 4); Thread.sleep(3000)
                            assertEquals(routes[step%4],D.route)
                            assertEquals(enabled,D.visible)
                            assertSame(holder,BuddyRuntimeHolder.getInstance(instrumentation.targetContext))
                            assertEquals(1,D.activeHosts)
                        } else Thread.sleep(30000)
                    } finally {
                        scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
                    }
                    val elapsed = (System.nanoTime()-start)/1_000_000_000.0
                    val sorted = frames.sorted()
                    val row = JSONObject()
                        .put("workload",if(navigate) "navigation" else "home_stationary")
                        .put("buddyEnabled",enabled).put("seconds",elapsed).put("warmupSeconds",10)
                        .put("screenrecord",false).put("frameReports",sorted.size).put("droppedMetricReports",dropped)
                        .put("totalDurationP95Ms",sorted.takeIf { it.isNotEmpty() }?.let { it[(it.size*.95).toInt().coerceAtMost(it.lastIndex)] } ?: JSONObject.NULL)
                        .put("totalDurationMaxMs",sorted.lastOrNull() ?: JSONObject.NULL)
                        .put("reportsOver33ms",sorted.count { it > 33.3 })
                        .put("pssBeforeKiB",beforePss).put("pssAfterKiB",memory())
                        .put("hostCompositions",D.hostCompositions-compositions)
                        .put("placementCalculations",D.placementCalculations-calculations)
                        .put("obstacleUpdates",(D.obstacleUpdates?.invoke() ?: 0L)-updates)
                        .put("activeHosts",D.activeHosts).put("peakHosts",D.peakHosts)
                        .put("repositoryIdentity",System.identityHashCode(holder.repository))
                        .put("controllerIdentity",System.identityHashCode(holder.homeController))
                        .put("cache",holder.repository.stats().toString())
                        .put("actualPresentedSpriteFrames",JSONObject.NULL)
                        .put("note","Window report sample; not FPS. No Choreographer counter. Debug build comparison only.")
                    rows.put(row)
                    File(directory(),"paired-benchmarks.json").writeText(rows.toString(2))
                    println("BENCHMARK_ROW "+row)
                }
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
                Thread.sleep(300)
                assertTrue(holder.homeController.state.value.isPaused)
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            }
            assertEquals(0,D.activeHosts)
        } finally { prefs.setEnabled(old.enabled) }
    }

    @Test fun navigationVideoProof() {
        configure()
        val prefs = BuddyPreferencesStore.getInstance(instrumentation.targetContext)
        prefs.setEnabled(true)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { MoneyLensTheme { MoneyLensNavHost(startDestination="home") } } }
            Thread.sleep(4000)
            assertTrue(D.visible)
            val startMarker = File(directory(),"video-start")
            startMarker.delete()
            File(directory(),"video-ready").writeText("home visible "+System.currentTimeMillis())
            println("VIDEO_READY_MONEYLENS_HOME")
            val deadline = System.currentTimeMillis()+180000
            while(!startMarker.exists() && System.currentTimeMillis()<deadline) Thread.sleep(200)
            assertTrue("Recording start marker missing",startMarker.exists())
            Thread.sleep(2000)
            val record = StringBuilder()
            for(index in listOf(0,1,2,3,0)) {
                tab(index); Thread.sleep(3000)
                assertEquals(routes[index],D.route); assertTrue(D.visible)
                record.append(System.currentTimeMillis()).append(" ").append(D.route).append(" ").append(D.mode).append("\n")
                Thread.sleep(2000)
            }
            File(directory(),"video-routes.txt").writeText(record.toString())
            println("VIDEO_ROUTES_COMPLETE")
            Thread.sleep(20000)
        }
    }

    @Test fun nativeKeyboardBackgroundAndSessionReset() {
        configure()
        val prefs = BuddyPreferencesStore.getInstance(instrumentation.targetContext)
        prefs.setEnabled(true)
        val holder = BuddyRuntimeHolder.getInstance(instrumentation.targetContext)
        fun findInput(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if(node == null) return null
            if(node.className?.toString() == "android.widget.EditText") return node
            for(i in 0 until node.childCount) findInput(node.getChild(i))?.let { return it }
            return null
        }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { MoneyLensTheme { MoneyLensNavHost(startDestination="home") } } }
            Thread.sleep(3000); tab(1); Thread.sleep(1000)
            val input = instrumentation.uiAutomation.windows.firstNotNullOfOrNull { findInput(it.root) }!!
            val b = android.graphics.Rect().also { input.getBoundsInScreen(it) }
            val now = android.os.SystemClock.uptimeMillis()
            for(action in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)) {
                val e = android.view.MotionEvent.obtain(now,android.os.SystemClock.uptimeMillis(),action,b.exactCenterX(),b.exactCenterY(),0)
                instrumentation.sendPointerSync(e); e.recycle()
            }
            scenario.onActivity { activity ->
                activity.currentFocus?.let { view ->
                    (activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                        .showSoftInput(view,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
            }
            var ime = false
            repeat(30) {
                if(!ime) {
                    scenario.onActivity { a ->
                        ime = androidx.core.view.ViewCompat.getRootWindowInsets(a.window.decorView)
                            ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
                    }
                    Thread.sleep(200)
                }
            }
            assertTrue("Real Android IME did not appear",ime)
            assertFalse(D.visible)
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            File(directory(),"real-ime.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
            instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            Thread.sleep(500); tab(0); Thread.sleep(1000)
            assertTrue(D.visible)
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED); Thread.sleep(300)
            assertTrue(holder.homeController.state.value.isPaused)
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); Thread.sleep(1000)
            assertTrue(D.visible)
            scenario.onActivity {
                holder.homeController.dispatch(BuddyEvent.SessionChanged("qa-02c-first"))
                holder.homeController.dispatch(BuddyEvent.Tap)
                holder.homeController.dispatch(BuddyEvent.SessionChanged("qa-02c-second"))
            }
            assertEquals("qa-02c-second",holder.homeController.state.value.activeSessionId)
            scenario.onActivity { holder.homeController.dispatch(BuddyEvent.SessionChanged(null)) }
        }
    }

    @Test fun inspectRecordedVideo() {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            retriever.setDataSource(File(directory(),"navigation.mp4").absolutePath)
            val duration = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
            assertTrue("Video too short",duration >= 30000)
            for(seconds in listOf(3,14,21,24,29,35)) {
                val bitmap = retriever.getFrameAtTime(seconds*1000000L,android.media.MediaMetadataRetriever.OPTION_CLOSEST)!!
                File(directory(),"video-frame-"+seconds+".png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
                }
                bitmap.recycle()
            }
            File(directory(),"video-inspection.json").writeText(JSONObject().put("durationMs",duration)
                .put("sampledSeconds",JSONArray(listOf(3,14,21,24,29,35))).toString(2))
        } finally { retriever.release() }
    }
}
