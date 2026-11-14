package com.moneylens.app

import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OriginalArtworkTest {
    @Test fun cafeExportContainsVisibleColoredArtwork() {
        val bytes = InstrumentationRegistry.getInstrumentation().targetContext.assets
            .open("figma/cafe-original.png.base64").use { Base64.decode(it.readBytes(), Base64.DEFAULT) }
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        try {
            assertEquals(102, bitmap.width)
            assertEquals(102, bitmap.height)
            val colors = mutableSetOf<Int>()
            var visible = 0
            for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if (Color.alpha(pixel) > 0) { visible++; colors.add(pixel) }
            }
            assertTrue("Figma export must not be empty or transparent", visible > 100)
            assertTrue("Reject the previous flat blank square", colors.size > 32)
        } finally { bitmap.recycle() }
    }
}
