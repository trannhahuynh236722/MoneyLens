package com.moneylens.app.buddy.ui

import androidx.compose.ui.geometry.Rect

/** Debug geometry/counters only; no Activity/financial records retained. */
internal object BuddyPlacementDiagnostics {
    var contentProbe: (@androidx.compose.runtime.Composable () -> Unit)? = null
    var route: String? = null
    var visible = false
    var viewport = Rect.Zero
    var contentViewport = Rect.Zero
    var buddy: Rect? = null
    var mode: String? = null
    var hiddenReason: String? = null
    var obstacleProvider: (() -> List<Rect>)? = null
    val obstacles get() = obstacleProvider?.invoke().orEmpty()
    var hostCompositions = 0L
    var placementCalculations = 0L
    var activeHosts = 0
    var peakHosts = 0
    var obstacleUpdates: (() -> Long)? = null
}
