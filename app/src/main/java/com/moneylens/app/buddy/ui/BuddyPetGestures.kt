package com.moneylens.app.buddy.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import com.moneylens.app.buddy.BuddyDirection
import com.moneylens.app.buddy.BuddyEvent
import kotlin.math.abs

private enum class Gesture { PENDING, PET, DRAG, LONG_PRESS }

internal suspend fun PointerInputScope.detectBuddyPetGestures(
    react: (BuddyEvent) -> Unit,
    startDrag: () -> Unit,
    drag: (Offset) -> Unit,
    endDrag: (Boolean) -> Unit
) {
    var lastCenterTap: Long? = null
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        val x = down.position.x / size.width
        val y = down.position.y / size.height
        val onHead = x in .20f.. .82f && y in .14f.. .52f
        var gesture = Gesture.PENDING
        var movement = Offset.Zero
        var released = false
        try {
            while (true) {
                val event = if (gesture == Gesture.PENDING) {
                    val remaining = (down.uptimeMillis + viewConfiguration.longPressTimeoutMillis -
                        android.os.SystemClock.uptimeMillis()).coerceAtLeast(1L)
                    withTimeoutOrNull(remaining) { awaitPointerEvent() }
                } else awaitPointerEvent()
                if (event == null) {
                    lastCenterTap = null
                    gesture = Gesture.LONG_PRESS
                    react(BuddyEvent.MenuOpen)
                    continue
                }
                if (event.changes.any { it.id != down.id && it.pressed }) break
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) break
                if (!change.pressed) {
                    change.consume()
                    released = true
                    if (gesture == Gesture.PENDING) {
                        when {
                            change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis -> {
                                lastCenterTap = null
                                react(BuddyEvent.MenuOpen)
                            }
                            x < .25f -> { lastCenterTap = null; react(BuddyEvent.FollowGaze(BuddyDirection.LEFT)) }
                            x > .75f -> { lastCenterTap = null; react(BuddyEvent.FollowGaze(BuddyDirection.RIGHT)) }
                            else -> {
                                val previous = lastCenterTap
                                if (previous != null && change.uptimeMillis - previous <= viewConfiguration.doubleTapTimeoutMillis) {
                                    lastCenterTap = null
                                    react(BuddyEvent.Happy)
                                } else {
                                    lastCenterTap = change.uptimeMillis
                                    react(BuddyEvent.Tap)
                                }
                            }
                        }
                    }
                    break
                }
                val delta = change.positionChange()
                movement += delta
                if (gesture == Gesture.PENDING && movement.getDistance() >= viewConfiguration.touchSlop) {
                    lastCenterTap = null
                    if (onHead && abs(movement.x) > abs(movement.y) * 1.25f) {
                        gesture = Gesture.PET
                        react(BuddyEvent.PetStart)
                    } else {
                        gesture = Gesture.DRAG
                        startDrag()
                        drag(movement)
                    }
                } else if (gesture == Gesture.DRAG) drag(delta)
                change.consume()
            }
        } finally {
            if (gesture == Gesture.PET) react(BuddyEvent.PetEnd)
            if (gesture == Gesture.DRAG) endDrag(released)
        }
    }
}
