package com.moneylens.app.buddy.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

/** Explicit modal ownership also covers sheets rendered in the same Android window. */
@Composable
fun BuddyHideWhileComposed() {
    val registry = LocalBuddyPlacement.current
    DisposableEffect(registry) {
        if(registry != null) registry.blockers++
        onDispose { if(registry != null) registry.blockers-- }
    }
}
