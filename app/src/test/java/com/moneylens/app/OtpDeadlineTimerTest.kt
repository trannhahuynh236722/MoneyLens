package com.moneylens.app

import com.moneylens.app.ui.screens.auth.OtpDeadlineTimerState
import org.junit.Assert.*
import org.junit.Test

class OtpDeadlineTimerTest {

    @Test
    fun timer_ComputesInitialRemainingAndCooldownCorrectly() {
        var wallTime = 1_000_000L
        var monotonicTime = 50_000L

        val timer = OtpDeadlineTimerState(
            initialExpiresInSeconds = 300L,
            initialCooldownSeconds = 60L,
            wallClockProvider = { wallTime },
            monotonicClockProvider = { monotonicTime }
        )

        assertEquals(300L, timer.remainingSeconds)
        assertEquals(60L, timer.cooldownSeconds)
        assertFalse(timer.isUncertain)
    }

    @Test
    fun backgroundingApp_MonotonicClockAdvances_DecrementsRemainingAccurately() {
        var wallTime = 1_000_000L
        var monotonicTime = 50_000L

        val timer = OtpDeadlineTimerState(
            initialExpiresInSeconds = 300L,
            initialCooldownSeconds = 60L,
            wallClockProvider = { wallTime },
            monotonicClockProvider = { monotonicTime }
        )

        // Simulating app being put in background for 75 seconds
        wallTime += 75_000L
        monotonicTime += 75_000L
        timer.tick()

        // 300 - 75 = 225
        assertEquals(225L, timer.remainingSeconds)
        // Cooldown was 60s, after 75s it should be 0
        assertEquals(0L, timer.cooldownSeconds)
        assertFalse(timer.isUncertain)
    }

    @Test
    fun backgroundingUntilExpired_EvaluatesToZeroImmediately() {
        var wallTime = 1_000_000L
        var monotonicTime = 50_000L

        val timer = OtpDeadlineTimerState(
            initialExpiresInSeconds = 300L,
            initialCooldownSeconds = 60L,
            wallClockProvider = { wallTime },
            monotonicClockProvider = { monotonicTime }
        )

        // App backgrounded for 350 seconds (exceeding 300s TTL)
        wallTime += 350_000L
        monotonicTime += 350_000L
        timer.tick()

        assertEquals(0L, timer.remainingSeconds)
        assertEquals(0L, timer.cooldownSeconds)
    }

    @Test
    fun rotationAndRecreation_SaverPreservesDeadlinesAndRecomputesAccurately() {
        var wallTime = 1_000_000L
        var monotonicTime = 50_000L

        val timer = OtpDeadlineTimerState(
            initialExpiresInSeconds = 300L,
            initialCooldownSeconds = 60L,
            wallClockProvider = { wallTime },
            monotonicClockProvider = { monotonicTime }
        )

        // Save state before configuration change
        val saved = listOf(timer.expireAtWallEpochMs, timer.cooldownAtWallEpochMs)

        // Simulating 30 seconds passing during rotation/activity recreation
        wallTime += 30_000L
        monotonicTime += 30_000L

        val restored = OtpDeadlineTimerState.fromSavedWallDeadlines(
            savedExpireWallMs = saved[0],
            savedCooldownWallMs = saved[1],
            wallClockProvider = { wallTime },
            monotonicClockProvider = { monotonicTime }
        )

        // 300 - 30 = 270 seconds
        assertEquals(270L, restored.remainingSeconds)
        // 60 - 30 = 30 seconds
        assertEquals(30L, restored.cooldownSeconds)
        assertFalse(restored.isUncertain)
    }

    @Test
    fun processRecreation_AfterLongDormancy_ExpiresImmediately() {
        var wallTime = 1_000_000L
        val initialTimer = OtpDeadlineTimerState(
            initialExpiresInSeconds = 300L,
            initialCooldownSeconds = 60L,
            wallClockProvider = { wallTime },
            monotonicClockProvider = { 10_000L }
        )
        val saved = listOf(initialTimer.expireAtWallEpochMs, initialTimer.cooldownAtWallEpochMs)

        // Process killed and restored after 15 minutes (900 seconds)
        wallTime += 900_000L
        val restored = OtpDeadlineTimerState.fromSavedWallDeadlines(
            savedExpireWallMs = saved[0],
            savedCooldownWallMs = saved[1],
            wallClockProvider = { wallTime },
            monotonicClockProvider = { 20_000L }
        )

        assertEquals(0L, restored.remainingSeconds)
        assertEquals(0L, restored.cooldownSeconds)
    }

    @Test
    fun uncertainClock_WhenWallClockTamperedOrCorrupted_MarksUncertainAndDisallowsSubmit() {
        var wallTime = 1_000_000L
        // Corrupted / invalid saved deadline (e.g. 0 or far future > 24 hours)
        val restoredCorrupted = OtpDeadlineTimerState.fromSavedWallDeadlines(
            savedExpireWallMs = 0L,
            savedCooldownWallMs = 0L,
            wallClockProvider = { wallTime },
            monotonicClockProvider = { 10_000L }
        )

        assertTrue(restoredCorrupted.isUncertain)
        assertEquals(0L, restoredCorrupted.remainingSeconds)
        assertEquals(0L, restoredCorrupted.cooldownSeconds)

        val restoredFarFuture = OtpDeadlineTimerState.fromSavedWallDeadlines(
            savedExpireWallMs = wallTime + 100_000_000L, // > 24 hours
            savedCooldownWallMs = wallTime + 50_000L,
            wallClockProvider = { wallTime },
            monotonicClockProvider = { 10_000L }
        )
        assertTrue(restoredFarFuture.isUncertain)
        assertEquals(0L, restoredFarFuture.remainingSeconds)
    }

    @Test
    fun resendOtp_UpdatesToNewDeadlinesProperly() {
        var wallTime = 1_000_000L
        var monotonicTime = 50_000L

        val timer = OtpDeadlineTimerState(
            initialExpiresInSeconds = 300L,
            initialCooldownSeconds = 60L,
            wallClockProvider = { wallTime },
            monotonicClockProvider = { monotonicTime }
        )

        // 60 seconds pass, cooldown expires
        wallTime += 60_000L
        monotonicTime += 60_000L
        timer.tick()
        assertEquals(240L, timer.remainingSeconds)
        assertEquals(0L, timer.cooldownSeconds)

        // User triggers resend, backend grants new TTL 300s and new cooldown 60s
        timer.setDeadlines(300L, 60L)
        assertEquals(300L, timer.remainingSeconds)
        assertEquals(60L, timer.cooldownSeconds)
        assertFalse(timer.isUncertain)
    }
}
