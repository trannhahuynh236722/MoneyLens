package com.moneylens.app.buddy

import java.io.File
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class BuddyDockMotionTest {
    private val catalog = BuddyAnimationCatalog.parse(listOf(File("src/main/assets/buddy/manifest.json"),
        File("app/src/main/assets/buddy/manifest.json")).first { it.isFile }.readText())

    @Test fun translationWaitsForNewPoseFrame() {
        val motion = BuddyDockMotion(catalog)
        motion.place(BuddyDockMotion.Lane("walk", -2f, 2f))
        assertNotNull(motion.start(run = false, direction = BuddyDirection.RIGHT))
        motion.next()
        motion.advance(.02f, 0f, .02f)
        val first = motion.offset
        motion.advance(.02f, .02f, .04f)
        assertEquals(first, motion.offset, 0f)
        motion.advance(.08f, .04f, .60f)
        assertTrue(motion.offset > first)
    }

    @Test fun rejectsNarrowLaneAndClampsMovement() {
        val motion = BuddyDockMotion(catalog)
        motion.place(BuddyDockMotion.Lane("narrow",-.05f,.05f))
        assertNull(motion.start(run = false))
        assertNull(motion.start(run = true))
        motion.place(BuddyDockMotion.Lane("wide",-2f,2f))
        assertNotNull(motion.start(run = false,BuddyDirection.RIGHT))
        motion.next()
        motion.advance(100f,0f,1f)
        assertTrue(motion.offset > 0f && motion.offset <= 2f)
        assertTrue(motion.place(null))
        assertEquals(0f,motion.offset,0f)
    }

    @Test fun strollChangesOffsetWithoutResettingSleepAndLosesLaneSafely() {
        val buddy = BuddyStateController(catalog,Random(42),BuddyAnimationProfile.VIRTUAL_PET)
        buddy.updateDockLane(BuddyDockMotion.Lane("dock",-2f,.1f))
        var time = 0L
        val clips = mutableSetOf<String>()
        fun advance(steps: Int) {
            repeat(steps) {
                buddy.onFrameTick(time)
                time += 50_000_000L
                clips.add(buddy.state.value.clipId)
                assertTrue(buddy.state.value.dockTravelWidths in -2f.. .1f)
                assertEquals(1f,buddy.state.value.fadeAlpha,0f)
            }
        }
        advance(280)
        assertTrue("walk_loop_left" in clips)
        assertTrue("walk_stop_left" in clips)
        assertTrue(buddy.state.value.dockTravelWidths < 0f)
        advance(2260)
        assertEquals("sleep_loop",buddy.state.value.clipId)

        val interrupted = BuddyStateController(catalog,Random(42),BuddyAnimationProfile.VIRTUAL_PET)
        interrupted.updateDockLane(BuddyDockMotion.Lane("before",-2f,.1f))
        interrupted.dispatch(BuddyEvent.StartWalk(BuddyDirection.LEFT))
        assertEquals("sit_to_stand_left",interrupted.state.value.clipId)
        interrupted.updateDockLane(null)
        assertEquals("idle",interrupted.state.value.clipId)
        assertEquals(0f,interrupted.state.value.dockTravelWidths,0f)
    }
}
