package com.moneylens.app.buddy

import java.io.File
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class BuddyPetAmbientTest {
    private class Clock {
        private val manifest = listOf(File("src/main/assets/buddy/manifest.json"),
            File("app/src/main/assets/buddy/manifest.json")).first { it.isFile }
        val buddy = BuddyStateController(BuddyAnimationCatalog.parse(manifest.readText()), Random(42),
            BuddyAnimationProfile.VIRTUAL_PET)
        val clips = mutableSetOf<String>()
        private var time = 0L

        init { buddy.onFrameTick(time) }

        fun advance(ms: Int) {
            repeat(ms / 50) {
                time += 50_000_000L
                buddy.onFrameTick(time)
                val state = buddy.state.value
                clips.add(state.clipId)
                assertEquals(1f, state.fadeAlpha, 0f)
            }
        }
    }

    @Test fun thresholdsAndNaturalWakePreserveTap() {
        val clock = Clock()
        val x = clock.buddy.state.value.normalizedX
        clock.advance(29_950)
        assertFalse("drowsy" in clock.clips)
        clock.advance(5_000)
        assertTrue(clock.clips.containsAll(listOf("drowsy","yawn")))
        clock.advance(25_000)
        assertFalse("relax_loop" in clock.clips)
        clock.advance(5_000)
        assertEquals("relax_loop",clock.buddy.state.value.clipId)
        clock.advance(54_000)
        assertFalse("sleep_loop" in clock.clips)
        clock.advance(9_000)
        assertEquals("sleep_loop",clock.buddy.state.value.clipId)
        clock.buddy.dispatch(BuddyEvent.Tap)
        clock.advance(6_000)
        assertTrue(clock.clips.containsAll(listOf("wake_up","stretch","return_idle","tap_reaction")))
        assertEquals("idle",clock.buddy.state.value.clipId)
        assertEquals(x,clock.buddy.state.value.normalizedX,0f)
    }

    @Test fun hiddenBackgroundAndHeldInputDoNotAdvanceTime() {
        val clock = Clock()
        clock.advance(20_000)
        clock.buddy.dispatch(BuddyEvent.VisibilityChanged(false))
        clock.advance(150_000)
        clock.buddy.dispatch(BuddyEvent.VisibilityChanged(true))
        clock.buddy.dispatch(BuddyEvent.AppLifecycleChanged(true))
        clock.advance(4_000)
        clock.buddy.dispatch(BuddyEvent.AppLifecycleChanged(false))
        clock.advance(150_000)
        clock.buddy.dispatch(BuddyEvent.AppLifecycleChanged(true))
        clock.advance(5_000)
        assertFalse("drowsy" in clock.clips)
        clock.advance(5_000)
        assertTrue("drowsy" in clock.clips)

        clock.clips.clear()
        clock.buddy.dispatch(BuddyEvent.AmbientInputChanged(true))
        clock.advance(180_000)
        assertFalse("relax_enter" in clock.clips)
        assertFalse("sleep_loop" in clock.clips)
        clock.buddy.dispatch(BuddyEvent.AmbientInputChanged(false))
        clock.advance(28_000)
        assertFalse("drowsy" in clock.clips)
        clock.advance(5_000)
        assertTrue("drowsy" in clock.clips)
    }
}
