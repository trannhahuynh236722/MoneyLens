package com.moneylens.app.buddy.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

internal enum class BuddyPlacementMode { NORMAL, COMPACT, DOCKED }
internal data class BuddyPlacement(val mode: BuddyPlacementMode, val position: Offset, val size: Float)

/** Automatic placement never replaces the user's persisted preference. */
internal fun adaptiveBuddyPosition(
    content: Rect, dock: Rect, preferred: Offset, normal: Float, compact: Float,
    obstacles: List<Rect>, clearance: Float, previous: BuddyPlacement? = null
): BuddyPlacement? {
    fun safe(p: BuddyPlacement) = content.contains(p.position) &&
        p.position.x + p.size <= content.right && p.position.y + p.size <= content.bottom &&
        obstacles.none { it.inflate(clearance).overlaps(Rect(p.position, androidx.compose.ui.geometry.Size(p.size,p.size))) }
    if (previous != null && previous.mode != BuddyPlacementMode.DOCKED && safe(previous)) return previous
    if (previous?.mode != BuddyPlacementMode.DOCKED) {
        nearestBuddyPosition(content,normal,preferred,obstacles,clearance)?.let {
            return BuddyPlacement(BuddyPlacementMode.NORMAL,it,normal)
        }
        nearestBuddyPosition(content,compact,preferred,obstacles,clearance)?.let {
            return BuddyPlacement(BuddyPlacementMode.COMPACT,it,compact)
        }
    }
    if (dock.width < compact || dock.height < compact || minOf(content.bottom,dock.top)-content.top < compact * 2) return null
    return BuddyPlacement(BuddyPlacementMode.DOCKED,
        Offset(preferred.x.coerceIn(dock.left,dock.right-compact),dock.top+(dock.height-compact)/2),compact)
}
