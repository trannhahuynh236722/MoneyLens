package com.moneylens.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.ocr.ReceiptOcrEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class ReceiptOcrEngineTest {

    private fun drawReceiptBitmap(lines: List<String>): Bitmap {
        val width = 800
        val height = 200 + lines.size * 60
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val paint = Paint().apply {
            color = Color.BLACK
            textSize = 36f
            isAntiAlias = true
        }

        var y = 80f
        for (line in lines) {
            canvas.drawText(line, 40f, y, paint)
            y += 60f
        }
        return bitmap
    }

    @Test
    fun testRealMlKitOcrProcessingOnGeneratedReceiptBitmap(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val lines = listOf(
            "SIÊU THỊ CO.OPMART NGUYỄN KIỆM",
            "Ngày 08/11/2026",
            "1. Sữa tươi Vinamilk 72.000",
            "2. Bánh mì Sandwich 25.000",
            "TỔNG CỘNG: 97.000 đ"
        )
        val bitmap = drawReceiptBitmap(lines)
        val result = ReceiptOcrEngine.processBitmap(context, bitmap)

        assertNotNull(result)
        assertTrue(result.rawText.isNotBlank())
        assertEquals("08/11/2026", result.date)
        assertEquals(97000L, result.amount)
    }

    @Test
    fun testMlKitOcrProcessingOnRotatedBitmap(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val lines = listOf(
            "HIGHLANDS COFFEE",
            "Ngày 07/11/2026",
            "Trà Đào Cam Sả 45.000",
            "TỔNG TIỀN THANH TOÁN: 45.000 VNĐ"
        )
        val originalBitmap = drawReceiptBitmap(lines)

        // Rotate bitmap 90 degrees clockwise
        val matrix = Matrix().apply { postRotate(90f) }
        val rotatedBitmap = Bitmap.createBitmap(
            originalBitmap, 0, 0,
            originalBitmap.width, originalBitmap.height,
            matrix, true
        )

        // Save rotated bitmap to temp file
        val tempFile = File(context.cacheDir, "test_rotated_receipt.jpg")
        FileOutputStream(tempFile).use { out ->
            rotatedBitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }

        // Pass rotationDegrees = 270f so ReceiptOcrEngine rotates image back upright for ML Kit
        val result = ReceiptOcrEngine.processReceiptImage(
            context = context,
            photoPath = tempFile.absolutePath,
            rotationDegrees = 270f
        )

        assertNotNull(result)
        assertTrue("Raw text should contain HIGHLANDS: ${result.rawText}", result.rawText.contains("HIGHLANDS", ignoreCase = true))
        assertEquals("07/11/2026", result.date)
        assertEquals(45000L, result.amount)

        // Cleanup
        runCatching { tempFile.delete() }
    }
}
