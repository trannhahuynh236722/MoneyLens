package com.moneylens.app.buddy.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.moneylens.app.buddy.BuddyDockMotion
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/** Geometry is in window pixels, clipped by Compose to the visible scroll viewport. */
class BuddyPlacementRegistry {
    var focusedInputs by mutableIntStateOf(0)
    var blockers by mutableIntStateOf(0)
    val regions = mutableMapOf<Any, Rect>()
    var revision by mutableIntStateOf(0)
        private set
    var updates = 0L
        private set
    fun update(key: Any, rect: Rect?) {
        if (regions[key] == rect) return
        if (rect == null) regions.remove(key) else regions[key] = rect
        updates++
        revision++
    }
}

internal val LocalBuddyPlacement = staticCompositionLocalOf<BuddyPlacementRegistry?> { null }

/** No layout/gesture changes, and a no-op outside the Debug global host. */
fun Modifier.buddyAvoid(): Modifier = composed {
    val registry = LocalBuddyPlacement.current
    if (registry == null) this else {
        val token = remember { Any() }
        DisposableEffect(registry, token) { onDispose { registry.update(token, null) } }
        this.onGloballyPositioned { coordinates ->
            val rect = coordinates.boundsInWindow()
            if (rect.width > 0f && rect.height > 0f) registry.update(token, rect)
            else registry.update(token, null)
        }
    }
}

/** Horizontal corridor containing the current sprite, bounded by protected content. */
internal fun safeBuddyLane(
    key: String, viewport: Rect, anchor: Offset, size: Float, obstacles: List<Rect>, clearance: Float
): BuddyDockMotion.Lane? {
    var left = viewport.left
    var right = viewport.right
    val sprite = Rect(anchor, androidx.compose.ui.geometry.Size(size, size))
    for (obstacle in obstacles) {
        val expanded = obstacle.inflate(clearance)
        if (expanded.bottom <= sprite.top || expanded.top >= sprite.bottom) continue
        when {
            expanded.right <= sprite.left -> left = maxOf(left, expanded.right)
            expanded.left >= sprite.right -> right = minOf(right, expanded.left)
            else -> return null
        }
    }
    if (left > sprite.left || right < sprite.right || size <= 0f) return null
    val minTravel = (left - sprite.left) / size
    val maxTravel = (right - sprite.right) / size
    if (maxTravel - minTravel < 0.5f) return null
    return BuddyDockMotion.Lane(key, minTravel, maxTravel)
}

/** Exact nearest point in the complement of axis-aligned forbidden regions; null means hide. */
internal fun nearestBuddyPosition(
    viewport: Rect, size: Float, preferred: Offset, obstacles: List<Rect>, clearance: Float = 0f
): Offset? {
    if (!size.isFinite() || size <= 0 || viewport.width < size || viewport.height < size) return null
    val maxX = viewport.right - size
    val maxY = viewport.bottom - size
    val desired = Offset(preferred.x.coerceIn(viewport.left, maxX), preferred.y.coerceIn(viewport.top, maxY))
    val expanded = obstacles.map { it.inflate(clearance) }
    fun safe(p: Offset) = expanded.none { it.overlaps(Rect(p.x, p.y, p.x + size, p.y + size)) }
    if (safe(desired)) return desired
    val xs = (listOf(viewport.left, maxX, desired.x) + expanded.flatMap { listOf(it.left - size, it.right) })
        .filter { it in viewport.left..maxX }.distinct()
    val ys = (listOf(viewport.top, maxY, desired.y) + expanded.flatMap { listOf(it.top - size, it.bottom) })
        .filter { it in viewport.top..maxY }.distinct()
    var best: Offset? = null
    var bestDistance = Float.POSITIVE_INFINITY
    for (x in xs) for (y in ys) {
        val point = Offset(x,y)
        val distance = (point-desired).getDistanceSquared()
        if (distance < bestDistance && safe(point)) { best = point; bestDistance = distance }
    }
    return best
}

/** Last-resort slot inside content, preferring whitespace over small protected controls. */
internal fun leastObstructedBuddyPosition(
    viewport: Rect, size: Float, preferred: Offset, obstacles: List<Rect>, clearance: Float
): Offset? {
    if (size <= 0f || viewport.width < size || viewport.height < size) return null
    nearestBuddyPosition(viewport, size, preferred, obstacles, clearance)?.let { return it }
    val maxX = viewport.right - size
    val maxY = viewport.bottom - size
    val candidatesX = (0..8).map { viewport.left + (maxX - viewport.left) * it / 8f }
    val candidatesY = (0..16).map { viewport.top + (maxY - viewport.top) * it / 16f }
    val expanded = obstacles.map { it.inflate(clearance) }
    return candidatesX.flatMap { x -> candidatesY.map { y -> Offset(x, y) } }
        .minByOrNull { point ->
            val sprite = Rect(point.x, point.y, point.x + size, point.y + size)
            val overlap = expanded.sumOf { obstacle ->
                val width = (minOf(sprite.right, obstacle.right) - maxOf(sprite.left, obstacle.left)).coerceAtLeast(0f)
                val height = (minOf(sprite.bottom, obstacle.bottom) - maxOf(sprite.top, obstacle.top)).coerceAtLeast(0f)
                (width * height / (obstacle.width * obstacle.height).coerceAtLeast(1f)).toDouble()
            }
            overlap + (point - preferred).getDistanceSquared().toDouble() / (viewport.width * viewport.height).coerceAtLeast(1f) * 0.01
        }
}
