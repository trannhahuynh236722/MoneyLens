package com.moneylens.app.buddy

import android.os.Debug
import android.view.Choreographer
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.moneylens.app.buddy.lab.BuddyAnimationLabActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class BuddyEngineAcceptanceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<BuddyAnimationLabActivity>()

    @Test
    fun verifyLabRendersAllGroupsGesturesAndMeasuresFramePacing() {
        // Disable autoAdvance so continuous 12fps sprite ticks don't block Espresso idling
        composeRule.mainClock.autoAdvance = false
        composeRule.mainClock.advanceTimeBy(100)

        // 1. Verify Lab header & BuddyOverlay hitbox are displayed
        composeRule.onNodeWithText("MoneyLens Buddy V2 — Animation Lab (Debug)").assertIsDisplayed()
        val buddyNode = composeRule.onNodeWithContentDescription("MoneyLens Buddy")
        buddyNode.assertIsDisplayed()

        // 2. Gesture arbitration: Tap -> tap_reaction (menu must NOT open)
        buddyNode.performClick()
        composeRule.mainClock.advanceTimeBy(200)
        composeRule.onNodeWithText("Chat AI").assertDoesNotExist()

        // 3. Gesture arbitration: Long press -> opens 4-action menu
        buddyNode.performTouchInput { longClick() }
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.onNodeWithText("Chat AI").assertIsDisplayed()
        composeRule.onNodeWithText("Thêm giao dịch").assertIsDisplayed()
        composeRule.onNodeWithText("Quét hóa đơn").assertIsDisplayed()
        composeRule.onNodeWithText("Dịch nhanh").assertIsDisplayed()

        // 4. Clicking a menu item (mock in Lab) closes menu and logs action without real backend
        composeRule.onNodeWithText("Chat AI").performClick()
        composeRule.mainClock.advanceTimeBy(600)
        composeRule.onNodeWithText("Log: QuickMenu selected (mock): Chat AI").assertIsDisplayed()
        composeRule.onNodeWithText("Thêm giao dịch").assertDoesNotExist()

        // 5. Head pet gesture (upper zone) & body drag gesture (lower zone)
        buddyNode.performTouchInput {
            swipeRight(startX = centerX, endX = centerX + 30f, durationMillis = 300)
        }
        composeRule.mainClock.advanceTimeBy(200)

        buddyNode.performTouchInput {
            swipeDown(
                startY = top + height * 0.72f,
                endY = top + height * 0.72f + 40f,
                durationMillis = 250
            )
        }
        composeRule.mainClock.advanceTimeBy(200)

        // 6. Measure real Choreographer frame pacing over 60 vsync ticks on main thread
        val frameDeltasMs = mutableListOf<Double>()
        val latch = CountDownLatch(1)
        composeRule.runOnUiThread {
            var lastNs = 0L
            var count = 0
            val cb = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    if (lastNs != 0L) {
                        frameDeltasMs.add((frameTimeNanos - lastNs) / 1_000_000.0)
                    }
                    lastNs = frameTimeNanos
                    count++
                    if (count < 60) {
                        Choreographer.getInstance().postFrameCallback(this)
                    } else {
                        latch.countDown()
                    }
                }
            }
            Choreographer.getInstance().postFrameCallback(cb)
        }
        assertTrue("Choreographer frame measurement timed out", latch.await(5, TimeUnit.SECONDS))

        val sorted = frameDeltasMs.sorted()
        val avgMs = frameDeltasMs.average()
        val measuredFps = if (avgMs > 0.0) 1000.0 / avgMs else 0.0
        val p95Ms = sorted[(sorted.size * 0.95).toInt().coerceIn(0, sorted.lastIndex)]
        val maxMs = sorted.last()
        val jankOver33Ms = frameDeltasMs.count { it > 33.3 }

        // 7. Verify all 60 clips in catalog decode cleanly with 0 master fallbacks and bounded cache
        val context = composeRule.activity
        val catalog = BuddyAnimationCatalog.fromAssets(context.assets)
        val repo = BuddyFrameRepository(context.assets, catalog)
        assertEquals(60, catalog.clips.size)

        var decodedFrames = 0
        val decodeStartNs = System.nanoTime()
        kotlinx.coroutines.runBlocking {
            for (clip in catalog.clips.values) {
                for (frameId in clip.frames) {
                    val bmp = repo.loadCharacterFrame(frameId, targetSizePx = 256)
                    assertTrue("Failed to decode $frameId in ${clip.id}", bmp != null)
                    decodedFrames++
                }
            }
        }
        val decodeMs = (System.nanoTime() - decodeStartNs) / 1_000_000.0
        val stats = repo.stats()
        assertEquals(0L, stats.masterFallbackCount)
        assertTrue("Cache exceeded 24 MiB budget: ${stats.usedBytes}", stats.usedBytes <= stats.maxBytes)

        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        val pssMb = memInfo.totalPss / 1024.0

        val report = String.format(
            Locale.US,
            "BUDDY_ACCEPTANCE_METRICS: measuredFps=%.1f, avgFrameMs=%.2f, p95FrameMs=%.2f, maxFrameMs=%.2f, jankOver33ms=%d/%d, clips=60, frameEntries=%d, decodeAllMs=%.1f, cacheUsed=%.2fMiB/%.1fMiB, hits=%d, misses=%d, evictions=%d, masterFB=%d, totalPss=%.1fMiB",
            measuredFps,
            avgMs,
            p95Ms,
            maxMs,
            jankOver33Ms,
            frameDeltasMs.size,
            decodedFrames,
            decodeMs,
            stats.usedBytes / (1024.0 * 1024.0),
            stats.maxBytes / (1024.0 * 1024.0),
            stats.hits,
            stats.misses,
            stats.evictions,
            stats.masterFallbackCount,
            pssMb
        )
        println(report)
        android.util.Log.i("BuddyAcceptance", report)
        repo.clear()
    }
}
