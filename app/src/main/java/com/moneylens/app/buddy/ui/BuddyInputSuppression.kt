package com.moneylens.app.buddy.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged

/** Hide during editing even with a physical keyboard (where IME insets remain zero). */
fun Modifier.buddyHideWhenFocused(): Modifier = composed {
    val registry = LocalBuddyPlacement.current
    if (registry == null) this else {
        val focused = remember { booleanArrayOf(false) }
        DisposableEffect(registry,focused) {
            onDispose {
                if(focused[0]) { registry.focusedInputs--; focused[0] = false }
            }
        }
        this.onFocusChanged {
            if(it.hasFocus != focused[0]) {
                registry.focusedInputs += if(it.hasFocus) 1 else -1
                focused[0] = it.hasFocus
            }
        }
    }
}
