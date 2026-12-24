package com.moneylens.app.ui.screens.auth

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

class OtpDeadlineTimerState(
    initialExpiresInSeconds: Long,
    initialCooldownSeconds: Long = 60L,
    private val wallClockProvider: () -> Long = { System.currentTimeMillis() },
    private val monotonicClockProvider: () -> Long = { SystemClock.elapsedRealtime() }
) {
    var expireAtWallEpochMs: Long = 0L
        private set
    var cooldownAtWallEpochMs: Long = 0L
        private set

    private var expireAtMonotonicMs: Long = 0L
    private var cooldownAtMonotonicMs: Long = 0L

    var remainingSeconds by mutableLongStateOf(0L)
        private set
    var cooldownSeconds by mutableLongStateOf(0L)
        private set
    var isUncertain by mutableStateOf(false)
        private set

    init {
        setDeadlines(initialExpiresInSeconds, initialCooldownSeconds)
    }

    fun setDeadlines(expiresInSeconds: Long, cooldownSeconds: Long) {
        val nowWall = wallClockProvider()
        val nowMono = monotonicClockProvider()

        val validExpires = expiresInSeconds.coerceAtLeast(0L)
        val validCooldown = cooldownSeconds.coerceAtLeast(0L)

        expireAtWallEpochMs = nowWall + validExpires * 1000L
        cooldownAtWallEpochMs = nowWall + validCooldown * 1000L

        expireAtMonotonicMs = nowMono + validExpires * 1000L
        cooldownAtMonotonicMs = nowMono + validCooldown * 1000L

        isUncertain = false
        recompute()
    }

    fun restoreFromWallDeadlines(savedExpireWallMs: Long, savedCooldownWallMs: Long) {
        val nowWall = wallClockProvider()
        val nowMono = monotonicClockProvider()

        expireAtWallEpochMs = savedExpireWallMs
        cooldownAtWallEpochMs = savedCooldownWallMs

        val remainingWallMs = savedExpireWallMs - nowWall
        val cooldownWallMs = savedCooldownWallMs - nowWall

        if (savedExpireWallMs <= 0L || remainingWallMs > 86400000L) {
            isUncertain = true
            expireAtMonotonicMs = nowMono
            cooldownAtMonotonicMs = nowMono
        } else {
            isUncertain = false
            expireAtMonotonicMs = nowMono + remainingWallMs.coerceAtLeast(0L)
            cooldownAtMonotonicMs = nowMono + cooldownWallMs.coerceAtLeast(0L)
        }
        recompute()
    }

    fun tick() {
        recompute()
    }

    private fun recompute() {
        if (isUncertain) {
            remainingSeconds = 0L
            cooldownSeconds = 0L
            return
        }

        val nowMono = monotonicClockProvider()
        val nowWall = wallClockProvider()

        val monoRemainingMs = expireAtMonotonicMs - nowMono
        val wallRemainingMs = expireAtWallEpochMs - nowWall

        val effectiveRemainingMs = minOf(monoRemainingMs, wallRemainingMs)
        remainingSeconds = if (effectiveRemainingMs > 0L) {
            (effectiveRemainingMs + 999L) / 1000L
        } else {
            0L
        }

        val monoCooldownMs = cooldownAtMonotonicMs - nowMono
        val wallCooldownMs = cooldownAtWallEpochMs - nowWall
        val effectiveCooldownMs = minOf(monoCooldownMs, wallCooldownMs)
        cooldownSeconds = if (effectiveCooldownMs > 0L) {
            (effectiveCooldownMs + 999L) / 1000L
        } else {
            0L
        }
    }

    companion object {
        fun fromSavedWallDeadlines(
            savedExpireWallMs: Long,
            savedCooldownWallMs: Long,
            wallClockProvider: () -> Long = { System.currentTimeMillis() },
            monotonicClockProvider: () -> Long = { SystemClock.elapsedRealtime() }
        ): OtpDeadlineTimerState {
            val state = OtpDeadlineTimerState(0L, 0L, wallClockProvider, monotonicClockProvider)
            state.restoreFromWallDeadlines(savedExpireWallMs, savedCooldownWallMs)
            return state
        }

        val Saver: Saver<OtpDeadlineTimerState, List<Long>> = Saver(
            save = { listOf(it.expireAtWallEpochMs, it.cooldownAtWallEpochMs) },
            restore = { list ->
                if (list.size >= 2) {
                    fromSavedWallDeadlines(list[0], list[1])
                } else {
                    OtpDeadlineTimerState(0L, 0L)
                }
            }
        )
    }
}

@Composable
fun rememberOtpDeadlineTimerState(
    initialExpiresInSeconds: Long,
    initialCooldownSeconds: Long = 60L
): OtpDeadlineTimerState {
    return rememberSaveable(saver = OtpDeadlineTimerState.Saver) {
        OtpDeadlineTimerState(initialExpiresInSeconds, initialCooldownSeconds)
    }
}
