package com.moneylens.app.buddy.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.moneylens.app.buddy.BuddyEvent
import com.moneylens.app.buddy.BuddyPreferencesStore
import com.moneylens.app.buddy.BuddyRuntimeHolder
import com.moneylens.app.ui.screens.home.components.rememberAreAnimatorsEnabled

/**
 * Debug-only Floating Buddy host for HOME (BUDDY-ENGINE-02A).
 * - Uses process-scoped BuddyRuntimeHolder (single catalog, 24 MiB cache, clock, and controller).
 * - Safe animation profile: Idle, Blink, and Tap reaction only; no menu or locomotion.
 * - Persists relative coordinates (xFraction, yFraction) and respects Settings toggle + Reduced Motion.
 */
@Composable
fun HomeFloatingBuddyOverlay(
    isHomeActive: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val holder = remember(context) { BuddyRuntimeHolder.getInstance(context) }
    val prefsStore = remember(context) { BuddyPreferencesStore.getInstance(context) }
    val prefs by prefsStore.state.collectAsState()
    val animatorsEnabled = rememberAreAnimatorsEnabled()

    LaunchedEffect(isHomeActive, prefs.enabled) {
        holder.homeController.dispatch(BuddyEvent.VisibilityChanged(isHomeActive && prefs.enabled))
    }

    LaunchedEffect(animatorsEnabled) {
        holder.homeController.dispatch(BuddyEvent.ReducedMotionChanged(!animatorsEnabled))
    }

    if (!isHomeActive || !prefs.enabled) return

    BuddyOverlay(
        catalog = holder.catalog,
        repository = holder.repository,
        controller = holder.homeController,
        buddySize = 104.dp,
        enableMenu = false,
        enablePet = false,
        applySystemBarInsets = false,
        initialXFraction = prefs.xFraction,
        initialYFraction = prefs.yFraction,
        onPositionFractionChanged = { x, y ->
            prefsStore.setPositionFraction(x, y)
        },
        modifier = modifier
    )
}
