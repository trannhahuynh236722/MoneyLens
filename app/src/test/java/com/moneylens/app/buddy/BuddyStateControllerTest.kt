package com.moneylens.app.buddy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class BuddyStateControllerTest {

    private fun loadCatalog(): BuddyAnimationCatalog {
        val candidates = listOf(
            File("app/src/main/assets/buddy/manifest.json"),
            File("src/main/assets/buddy/manifest.json")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate buddy/manifest.json")
        return BuddyAnimationCatalog.parse(file.readText(Charsets.UTF_8))
    }

    @Test
    fun virtualPetReactionsJoinIdleWithoutFadingOrMoving() {
        val controller = BuddyStateController(loadCatalog(), Random(42), BuddyAnimationProfile.VIRTUAL_PET)
        var now = 0L
        fun tick(count: Int) {
            repeat(count) {
                now += 50_000_000L
                controller.onFrameTick(now)
                assertEquals(1f, controller.state.value.fadeAlpha, 0f)
                assertTrue(controller.state.value.activeFx.isEmpty())
            }
        }
        val originalX = controller.state.value.normalizedX
        for ((event, clip) in listOf(
            BuddyEvent.Tap to "tap_reaction",
            BuddyEvent.FollowGaze(BuddyDirection.LEFT) to "curious_left",
            BuddyEvent.FollowGaze(BuddyDirection.RIGHT) to "curious_right",
            BuddyEvent.Startle to "startle",
            BuddyEvent.Happy to "jump_happy"
        )) {
            controller.dispatch(event)
            repeat(60) { if (controller.state.value.clipId != clip) tick(1) }
            assertEquals(clip, controller.state.value.clipId)
            repeat(40) { if (controller.state.value.clipId != "idle") tick(1) }
            assertEquals("idle", controller.state.value.clipId)
            assertEquals(originalX, controller.state.value.normalizedX, 0f)
        }
        for (event in listOf(BuddyEvent.StartWalk(BuddyDirection.LEFT),
            BuddyEvent.StartRun(BuddyDirection.RIGHT), BuddyEvent.AmbientTick(180_000L,false))) {
            controller.dispatch(event)
            assertEquals("idle", controller.state.value.clipId)
        }
    }

    @Test
    fun virtualPetReleaseCompletesEntryOrLoopBeforeExitAndClearsOnHide() {
        val controller = BuddyStateController(loadCatalog(), Random(42), BuddyAnimationProfile.VIRTUAL_PET)
        var now = 0L
        fun tick() {
            now += 50_000_000L
            controller.onFrameTick(now)
            assertEquals(1f, controller.state.value.fadeAlpha, 0f)
        }
        controller.dispatch(BuddyEvent.PetStart)
        assertEquals("pet_enter", controller.state.value.clipId)
        controller.dispatch(BuddyEvent.PetEnd)
        val observed = mutableSetOf<String>()
        repeat(26) { tick(); observed.add(controller.state.value.clipId) }
        assertTrue("pet_exit" in observed)
        assertFalse("pet_loop" in observed)
        assertEquals("idle", controller.state.value.clipId)
        controller.dispatch(BuddyEvent.PetStart)
        repeat(60) { if (controller.state.value.clipId != "pet_loop") tick() }
        assertEquals("pet_loop", controller.state.value.clipId)
        controller.dispatch(BuddyEvent.VisibilityChanged(false))
        assertEquals("idle", controller.state.value.clipId)
        assertTrue(controller.state.value.isPaused)
    }

    @Test
    fun clockComputesLoopAndOneShotFramesAt12And16Fps() {
        // 12 fps: 1 frame = 83.33ms. At 250ms -> frame 3
        val loop12 = BuddyStateController.computeFrameSample(
            elapsedNs = 250_000_000L,
            fps = 12,
            frameCount = 24,
            mode = BuddyClipMode.LOOP
        )
        assertEquals(3, loop12.frameIndex)
        assertFalse(loop12.completed)

        // Wrap around at 2000ms (24 frames at 12fps = 2.0s) -> frame 0
        val wrap12 = BuddyStateController.computeFrameSample(
            elapsedNs = 2_000_000_000L,
            fps = 12,
            frameCount = 24,
            mode = BuddyClipMode.LOOP
        )
        assertEquals(0, wrap12.frameIndex)

        // 16 fps one-shot with 12 frames (0.75s): at 1.0s -> clamped to 11, completed = true
        val oneShot16 = BuddyStateController.computeFrameSample(
            elapsedNs = 1_000_000_000L,
            fps = 16,
            frameCount = 12,
            mode = BuddyClipMode.ONE_SHOT
        )
        assertEquals(11, oneShot16.frameIndex)
        assertTrue(oneShot16.completed)
    }

    @Test
    fun backgroundPauseDoesNotCompensateElapsedTimeOnResume() {
        val catalog = loadCatalog()
        val controller = BuddyStateController(catalog, Random(42))

        // Tick at t=0 and t=85ms -> frame 1
        controller.onFrameTick(1_000_000_000L)
        controller.onFrameTick(1_085_000_000L)
        assertEquals(1, controller.state.value.frameIndex)

        // App goes to background for 60 seconds
        controller.dispatch(BuddyEvent.AppLifecycleChanged(false))
        assertTrue(controller.state.value.isPaused)
        controller.onFrameTick(61_085_000_000L) // ignored while paused
        assertEquals(1, controller.state.value.frameIndex)

        // Resume at t=61.085s -> first tick sets baseline, does not jump
        controller.dispatch(BuddyEvent.AppLifecycleChanged(true))
        assertFalse(controller.state.value.isPaused)
        controller.onFrameTick(61_085_000_000L)
        assertEquals(1, controller.state.value.frameIndex)
    }

    @Test
    fun fakeEventsRouteToCorrectClipsFxAndDeduplicateSuccess() {
        val catalog = loadCatalog()
        val controller = BuddyStateController(catalog, Random(1))
        controller.dispatch(BuddyEvent.ReducedMotionChanged(true)) // instant switch for deterministic test
        controller.dispatch(BuddyEvent.SessionChanged("session-A"))

        // OCR started -> receipt_scan_steady (not jump_happy)
        controller.dispatch(BuddyEvent.ReceiptOcrStarted("op-ocr-1", "session-A"))
        assertEquals("receipt_scan_steady", controller.state.value.clipId)

        // Request pending -> processing + processing_spinner FX
        controller.dispatch(BuddyEvent.RequestPending("op-req-1", "session-A"))
        assertEquals("processing", controller.state.value.clipId)
        assertEquals(listOf("processing_spinner"), controller.state.value.activeFx.map { it.spec.id })

        // Thinking has NO spinner FX
        controller.dispatch(BuddyEvent.UserIdleThought("op-think-1", "session-A"))
        assertEquals("thinking", controller.state.value.clipId)
        assertTrue(controller.state.value.activeFx.isEmpty())

        // Mic permission denied -> VoiceListeningActive ignored
        controller.dispatch(BuddyEvent.VoiceListeningActive("op-mic-1", "session-A", hasMicPermission = false))
        assertEquals("thinking", controller.state.value.clipId)

        // Save confirmed -> jump_happy + sparkle, exactly once per operationId
        controller.dispatch(BuddyEvent.TransactionSavedConfirmed("op-save-1", "session-A"))
        assertEquals("jump_happy", controller.state.value.clipId)
        assertEquals(listOf("sparkle"), controller.state.value.activeFx.map { it.spec.id })
        val genAfterFirstSave = controller.state.value.playbackGeneration

        // Duplicate confirmation for same operationId is ignored
        controller.dispatch(BuddyEvent.TransactionSavedConfirmed("op-save-1", "session-A"))
        assertEquals(genAfterFirstSave, controller.state.value.playbackGeneration)

        // Stale event from old session ignored after account switch
        controller.dispatch(BuddyEvent.SessionChanged("session-B"))
        assertEquals("idle", controller.state.value.clipId)
        assertNull(controller.state.value.activeOperationId)
        controller.dispatch(BuddyEvent.RequestFailed("op-old", "session-A"))
        assertEquals("idle", controller.state.value.clipId)
    }

    @Test
    fun ambientProgressionRespectsBusyInputAndLocomotionClampsX() {
        val catalog = loadCatalog()
        val controller = BuddyStateController(catalog, Random(7))
        controller.dispatch(BuddyEvent.ReducedMotionChanged(true))

        // Busy input prevents ambient sleep
        controller.dispatch(BuddyEvent.AmbientTick(idleDurationMs = 150_000L, isUserBusyInput = true))
        assertEquals("idle", controller.state.value.clipId)

        // Idle 30s -> drowsy
        controller.dispatch(BuddyEvent.AmbientTick(idleDurationMs = 35_000L, isUserBusyInput = false))
        assertEquals("drowsy", controller.state.value.clipId)

        // Locomotion X only moves in walk/run phases and stays within safe bounds
        controller.dispatch(BuddyEvent.ReducedMotionChanged(false))
        controller.dispatch(BuddyEvent.PlayDirectClip("walk_loop_right"))
        var t = 1_000_000_000L
        controller.onFrameTick(t)
        // Advance through 80ms fade out + 80ms fade in + 200ms walk
        repeat(10) {
            t += 50_000_000L
            controller.onFrameTick(t)
        }
        assertTrue(controller.state.value.normalizedX > 0.5f)
        assertTrue(controller.state.value.normalizedX <= 0.92f)
    }

    @Test
    fun repositorySampleSizeCalculationRespectsTargetDisplaySize() {
        assertEquals(1, BuddyFrameRepository.computeSampleSize(512, 512, 512))
        assertEquals(2, BuddyFrameRepository.computeSampleSize(512, 512, 256))
        assertEquals(4, BuddyFrameRepository.computeSampleSize(512, 512, 128))
    }

    @Test
    fun homeSafeProfileOnlyAllowsIdleBlinkTapAndNeverFadesBetweenIdleAndBlink() {
        val catalog = loadCatalog()
        val controller = BuddyStateController(catalog, Random(1), BuddyAnimationProfile.HOME_SAFE)

        // Menu, Pet, Walk, Run, Ambient sleep, and Functional events are ignored
        controller.dispatch(BuddyEvent.MenuOpen)
        assertFalse(controller.state.value.isMenuOpen)
        assertEquals("idle", controller.state.value.clipId)

        controller.dispatch(BuddyEvent.StartWalk(BuddyDirection.RIGHT))
        assertEquals("idle", controller.state.value.clipId)

        controller.dispatch(BuddyEvent.AmbientTick(150_000L, isUserBusyInput = false))
        assertEquals("idle", controller.state.value.clipId)

        controller.dispatch(BuddyEvent.ReceiptOcrStarted("op1", "s1"))
        assertEquals("idle", controller.state.value.clipId)

        // Tap triggers tap_reaction without fade-through disappearance
        controller.dispatch(BuddyEvent.Tap)
        assertEquals("tap_reaction", controller.state.value.clipId)
        assertEquals(1.0f, controller.state.value.fadeAlpha, 0.001f)
        assertFalse(controller.state.value.isTransitioning)

        // Advance until tap_reaction completes -> returns to idle with fadeAlpha == 1.0f
        var t = 1_000_000_000L
        controller.onFrameTick(t)
        repeat(15) {
            t += 100_000_000L
            controller.onFrameTick(t)
        }
        assertEquals("idle", controller.state.value.clipId)
        assertEquals(1.0f, controller.state.value.fadeAlpha, 0.001f)
        assertFalse(controller.state.value.isTransitioning)
    }
}
