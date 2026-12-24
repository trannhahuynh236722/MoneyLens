package com.moneylens.app.buddy

import android.os.Debug
import android.view.Choreographer
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.moneylens.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class HomeFloatingBuddyAcceptanceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun verifyFloatingBuddyOnHomeAndMeasure30sFramePacing() {
        val context = composeRule.activity
        val prefsStore = BuddyPreferencesStore.getInstance(context)
        prefsStore.setEnabled(true)
        prefsStore.setPositionFraction(1f, 1f)

        // Disable autoAdvance so 12fps sprite ticks on HOME never block Espresso idling
        composeRule.mainClock.autoAdvance = false
        for (i in 0 until 25) {
            Thread.sleep(300)
            composeRule.mainClock.advanceTimeBy(300)
            if (composeRule.onAllNodesWithText("Bỏ qua").fetchSemanticsNodes().isNotEmpty()) {
                composeRule.onNodeWithText("Bỏ qua").performClick()
            }
            if (composeRule.onAllNodesWithText("Dùng ngay").fetchSemanticsNodes().isNotEmpty()) {
                composeRule.onNodeWithText("Dùng ngay").performClick()
            }
            if (composeRule.onAllNodesWithText("Xin chào,").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithContentDescription("MoneyLens Buddy").fetchSemanticsNodes().isNotEmpty()
            ) {
                break
            }
        }
        composeRule.mainClock.advanceTimeBy(300)

        // 1. Verify exactly ONE Buddy on HOME
        composeRule.onAllNodesWithContentDescription("MoneyLens Buddy").assertCountEquals(1)
        val buddyNode = composeRule.onNodeWithContentDescription("MoneyLens Buddy")
        buddyNode.assertIsDisplayed()

        // 2. Verify Tap triggers tap_reaction and Long-press does NOT open menu in ENGINE-02A
        buddyNode.performClick()
        composeRule.mainClock.advanceTimeBy(200)
        val holder = BuddyRuntimeHolder.getInstance(context)
        assertEquals("tap_reaction", holder.homeController.state.value.clipId)

        buddyNode.performTouchInput { longClick() }
        composeRule.mainClock.advanceTimeBy(200)
        assertFalse(holder.homeController.state.value.isMenuOpen)
        composeRule.onNodeWithText("Chat AI").assertDoesNotExist()

        // 3. Verify drag updates & persists relative coordinates
        buddyNode.performTouchInput {
            swipeLeft(startX = centerX, endX = centerX - 180f, durationMillis = 300)
        }
        composeRule.mainClock.advanceTimeBy(200)
        assertTrue(
            "Expected xFraction < 1.0 after dragging left, got ${prefsStore.state.value.xFraction}",
            prefsStore.state.value.xFraction < 0.99f
        )

        // 4. Verify Reduced Motion & Background Pause
        holder.homeController.dispatch(BuddyEvent.ReducedMotionChanged(true))
        assertTrue(holder.homeController.state.value.reducedMotion)
        holder.homeController.dispatch(BuddyEvent.ReducedMotionChanged(false))

        holder.homeController.dispatch(BuddyEvent.AppLifecycleChanged(false))
        assertTrue(holder.homeController.state.value.isPaused)
        holder.homeController.dispatch(BuddyEvent.AppLifecycleChanged(true))
        assertFalse(holder.homeController.state.value.isPaused)

        // 5. Measure 30 seconds of live Choreographer frame pacing on HOME
        composeRule.mainClock.autoAdvance = true
        val frameDeltasMs = mutableListOf<Double>()
        val latch = CountDownLatch(1)
        val endNsTarget = System.nanoTime() + 30_500_000_000L

        composeRule.runOnUiThread {
            var lastNs = 0L
            val cb = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    if (lastNs != 0L) {
                        frameDeltasMs.add((frameTimeNanos - lastNs) / 1_000_000.0)
                    }
                    lastNs = frameTimeNanos
                    if (System.nanoTime() < endNsTarget) {
                        Choreographer.getInstance().postFrameCallback(this)
                    } else {
                        latch.countDown()
                    }
                }
            }
            Choreographer.getInstance().postFrameCallback(cb)
        }

        // Periodically tap Buddy during the 30s window to simulate real interaction
        repeat(6) {
            Thread.sleep(4500)
            runCatching {
                composeRule.runOnUiThread {
                    holder.homeController.dispatch(BuddyEvent.Tap)
                }
            }
        }

        assertTrue("30s Choreographer benchmark timed out", latch.await(40, TimeUnit.SECONDS))

        val sorted = frameDeltasMs.sorted()
        val avgMs = frameDeltasMs.average()
        val measuredFps = if (avgMs > 0.0) 1000.0 / avgMs else 0.0
        val p95Ms = sorted[(sorted.size * 0.95).toInt().coerceIn(0, sorted.lastIndex)]
        val maxMs = sorted.last()
        val jankOver33Ms = frameDeltasMs.count { it > 33.3 }

        val stats = holder.repository.stats()
        assertEquals(0L, stats.masterFallbackCount)
        assertTrue("Cache exceeded 24 MiB", stats.usedBytes <= stats.maxBytes)

        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        val pssMb = memInfo.totalPss / 1024.0

        val summary = String.format(
            Locale.US,
            "HOME_30S_METRICS: frames=%d, measuredFps=%.1f, avgFrameMs=%.2f, p95FrameMs=%.2f, maxFrameMs=%.2f, jankOver33ms=%d, cacheUsed=%.2fMiB/%.1fMiB, hits=%d, misses=%d, evictions=%d, masterFB=%d, totalPss=%.1fMiB",
            frameDeltasMs.size,
            measuredFps,
            avgMs,
            p95Ms,
            maxMs,
            jankOver33Ms,
            stats.usedBytes / (1024.0 * 1024.0),
            stats.maxBytes / (1024.0 * 1024.0),
            stats.hits,
            stats.misses,
            stats.evictions,
            stats.masterFallbackCount,
            pssMb
        )
        println(summary)
        android.util.Log.i("HomeBuddy02A", summary)
    }
}
