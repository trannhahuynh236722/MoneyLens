package com.moneylens.app.buddy

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.moneylens.app.buddy.ui.nearestBuddyPosition
import org.junit.Assert.*
import org.junit.Test

class BuddySafePlacementTest {
    private val viewport = Rect(0f, 0f, 400f, 800f)
    @Test fun retainsValidUserPreference() {
        assertTrue(Offset(200f, 200f) == nearestBuddyPosition(viewport, 104f, Offset(200f,200f), listOf(Rect(0f,0f,100f,100f))))
    }
    @Test fun movesToNearestBoundaryWithoutCoveringDates() {
        val dates = Rect(0f, 600f, 400f, 700f)
        val result = nearestBuddyPosition(viewport, 104f, Offset(290f,610f), listOf(dates))!!
        assertEquals(496f, result.y, 0.001f)
        assertFalse(dates.overlaps(Rect(result.x,result.y,result.x+104,result.y+104)))
    }
    @Test fun hidesWhenNoSlotExists() {
        assertNull(nearestBuddyPosition(viewport,104f,Offset.Zero,listOf(viewport)))
        assertNull(nearestBuddyPosition(Rect(0f,0f,100f,100f),104f,Offset.Zero,emptyList()))
    }
    @Test fun scrollResizeAndImeObstaclesAreRecomputed() {
        val desired = Offset(290f,690f)
        val before = nearestBuddyPosition(viewport,104f,desired,emptyList())!!
        val keyboard = Rect(0f,400f,400f,800f)
        val after = nearestBuddyPosition(viewport,104f,desired,listOf(keyboard))!!
        assertTrue(after.y + 104 <= 400)
        assertTrue(before == nearestBuddyPosition(viewport,104f,desired,emptyList()))
    }
    @Test fun clearanceAndAllObstaclesAreRespected() {
        val blocks = listOf(Rect(100f,100f,300f,400f),Rect(0f,600f,400f,800f))
        val result = nearestBuddyPosition(viewport,104f,Offset(200f,500f),blocks,8f)!!
        assertTrue(blocks.none { it.inflate(8f).overlaps(Rect(result.x,result.y,result.x+104,result.y+104)) })
    }
}
