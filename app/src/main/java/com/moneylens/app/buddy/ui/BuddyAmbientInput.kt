package com.moneylens.app.buddy.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.moneylens.app.buddy.BuddyEvent
import com.moneylens.app.buddy.BuddyStateController

/** Observe touches before children consume them without changing the gesture's owner. */
internal fun Modifier.observeBuddyActivity(controller: BuddyStateController): Modifier = pointerInput(controller) {
    try {
        awaitPointerEventScope {
            var active = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val state = controller.state.value
                val pressed = state.isVisible && !state.isPaused && event.changes.any { it.pressed }
                if (active != pressed) {
                    active = pressed
                    controller.dispatch(BuddyEvent.AmbientInputChanged(active))
                }
                if (state.isVisible && !state.isPaused && event.changes.any { it.scrollDelta != Offset.Zero }) {
                    controller.dispatch(BuddyEvent.WakeFromAmbient)
                }
            }
        }
    } finally {
        controller.dispatch(BuddyEvent.AmbientInputChanged(false))
    }
}
