package com.moneylens.app.buddy

import androidx.compose.ui.geometry.Offset
import com.moneylens.app.buddy.ui.radialCenter
import org.junit.Assert.*
import org.junit.Test

class BuddyRadialGeometryTest {
    @Test fun radialMenuStaysWithinViewportFromEveryCorner() {
        for (anchor in listOf(Offset(4f,4f),Offset(356f,4f),Offset(4f,636f),Offset(356f,636f))) {
            val center = radialCenter(anchor,38f,123f,360f,640f)
            assertTrue(center.x in 123f..237f)
            assertTrue(center.y in 123f..517f)
            assertTrue(kotlin.math.abs(center.y-anchor.y) >= 161f)
        }
    }
}
