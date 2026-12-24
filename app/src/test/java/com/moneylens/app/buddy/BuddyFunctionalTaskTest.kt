package com.moneylens.app.buddy

import com.moneylens.app.buddy.ui.BuddyTaskContext
import com.moneylens.app.buddy.ui.BuddyTaskScreen
import com.moneylens.app.buddy.ui.BuddyTaskScope
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class BuddyFunctionalTaskTest {
    private val catalog = BuddyAnimationCatalog.parse(
        listOf(File("src/main/assets/buddy/manifest.json"), File("app/src/main/assets/buddy/manifest.json"))
            .first(File::isFile).readText()
    )
    private val controller = BuddyStateController(catalog, profile = BuddyAnimationProfile.VIRTUAL_PET)
    private val state get() = controller.state.value
    private var now = 0L

    private fun scope(sessionId: String? = null) =
        BuddyTaskScope(BuddyTaskContext(controller, sessionId, BuddyTaskScreen.FORM))

    private fun tickUntilIdle() {
        repeat(150) {
            if (state.clipId == "idle") return
            now += 50_000_000L
            controller.onFrameTick(now)
        }
        fail("Did not return to Idle from ${state.clipId}")
    }

    @Test fun functionalClipsPreemptPetAndCancelToIdle() {
        controller.dispatch(BuddyEvent.MenuOpen)
        assertTrue(state.isMenuOpen)
        val task = scope()
        task.show(BuddyTaskPhase.RECEIPT_SCAN)
        assertFalse(state.isMenuOpen)
        assertEquals("receipt_scan_steady", state.clipId)
        controller.dispatch(BuddyEvent.Tap)
        controller.dispatch(BuddyEvent.MenuOpen)
        assertEquals("receipt_scan_steady", state.clipId)
        assertFalse(state.isMenuOpen)
        task.show(BuddyTaskPhase.PROCESSING)
        assertEquals("processing", state.clipId)
        task.show(BuddyTaskPhase.THINKING)
        assertEquals("thinking", state.clipId)
        task.dispose()
        assertEquals("idle", state.clipId)
        assertNull(state.activeOperationId)
    }

    @Test fun staleOperationsAndPriorSessionsCannotOverwriteActiveTask() {
        controller.dispatch(BuddyEvent.SessionChanged("first"))
        val old = scope("first")
        old.show(BuddyTaskPhase.PROCESSING)
        val next = scope("first")
        next.show(BuddyTaskPhase.PRODUCT_SCAN)
        val operation = state.activeOperationId
        old.show(BuddyTaskPhase.ERROR)
        old.saved("fake:1")
        old.dispose()
        assertEquals(operation, state.activeOperationId)
        assertEquals("product_scan", state.clipId)

        controller.dispatch(BuddyEvent.SessionChanged("second"))
        next.show(BuddyTaskPhase.THINKING)
        next.saved("fake:1")
        scope("first").show(BuddyTaskPhase.ERROR)
        assertNull(state.activeOperationId)
        assertEquals("idle", state.clipId)
    }

    @Test fun confirmedSaveIsOneShotAndDeduplicatedAcrossScopes() {
        val task = scope()
        task.show(BuddyTaskPhase.PROCESSING)
        task.saved("fake:1")
        assertEquals("jump_happy", state.clipId)
        val generation = state.playbackGeneration
        task.saved("fake:1")
        task.dispose()
        assertEquals(generation, state.playbackGeneration)
        tickUntilIdle()

        val retry = scope()
        retry.show(BuddyTaskPhase.PROCESSING)
        retry.saved("fake:1")
        assertEquals("idle", state.clipId)
    }

    @Test fun loopingErrorReturnsToIdleAndReadyStateDoesNotReplayIt() {
        val task = scope()
        task.show(BuddyTaskPhase.PROCESSING)
        task.show(BuddyTaskPhase.ERROR)
        assertEquals("error", state.clipId)
        tickUntilIdle()
        task.show(BuddyTaskPhase.ERROR)
        assertEquals("idle", state.clipId)
        task.show(null)
        task.show(BuddyTaskPhase.PROCESSING)
        assertEquals("processing", state.clipId)
    }
}
