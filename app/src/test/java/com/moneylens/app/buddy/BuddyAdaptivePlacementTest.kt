package com.moneylens.app.buddy

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.moneylens.app.buddy.ui.*
import org.junit.Assert.*
import org.junit.Test

class BuddyAdaptivePlacementTest {
    private val content = Rect(0f,0f,400f,600f)
    private val dock = Rect(0f,600f,400f,684f)
    @Test fun savedNormalPositionWins() {
        val p = adaptiveBuddyPosition(content,dock,Offset(20f,30f),104f,76f,emptyList(),0f)!!
        assertEquals(BuddyPlacementMode.NORMAL,p.mode); assertEquals(Offset(20f,30f),p.position)
    }
    @Test fun compactFitsWhenNormalCannot() {
        val p = adaptiveBuddyPosition(Rect(0f,0f,80f,600f),Rect(0f,600f,80f,684f),
            Offset.Zero,104f,76f,emptyList(),0f)!!
        assertEquals(BuddyPlacementMode.COMPACT,p.mode)
    }
    @Test fun blockedContentUsesReservedDock() {
        val p = adaptiveBuddyPosition(content,dock,Offset.Zero,104f,76f,listOf(content),0f)!!
        assertEquals(BuddyPlacementMode.DOCKED,p.mode)
        assertTrue(p.position.y >= content.bottom)
    }
    @Test fun dockRemainsStableWhenScrollingFreesContent() {
        val p = adaptiveBuddyPosition(content,dock,Offset.Zero,104f,76f,listOf(content),0f)!!
        assertEquals(p,adaptiveBuddyPosition(content,dock,Offset.Zero,104f,76f,emptyList(),0f,p))
    }
    @Test fun safeAutomaticSlotRemainsStable() {
        val p = BuddyPlacement(BuddyPlacementMode.NORMAL,Offset(200f,200f),104f)
        assertEquals(p,adaptiveBuddyPosition(content,dock,Offset.Zero,104f,76f,emptyList(),0f,p))
    }
    @Test fun specialSmallWindowHides() {
        assertNull(adaptiveBuddyPosition(Rect(0f,0f,70f,100f),Rect(0f,100f,70f,184f),
            Offset.Zero,104f,76f,emptyList(),0f))
    }
}
