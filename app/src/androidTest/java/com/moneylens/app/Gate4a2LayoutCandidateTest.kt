package com.moneylens.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.moneylens.app.data.smartsnap.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class Gate4a2LayoutCandidateTest {
    @Test fun pairedOcrOnSixFrozenCrops() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val input = File(context.cacheDir, "gate3d-router")
        val manifest = File(input, "manifest.json").readBytes()
        val hash = CloudImageCropPreparer.sha256Hex(manifest)
        assertEquals("5b46feefed0b48d1f55500d980016764336d74ab289b0fbb67309282f6e57712", hash)
        val output = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "gate4a2-").toFile()
        val cases = JsonParser.parseString(manifest.toString(Charsets.UTF_8)).asJsonObject.getAsJsonArray("cases")
        val focus = ProductRoiEvidence(NormalizedProductRoi(0f, 0f, 1f, 1f),
            ProductFocusState.USER_SELECTED, null, 0, userSelected = true)
        val quickScan = QuickScanEngine()
        val comparisons = cases.mapIndexed { index, value ->
            val row = value.asJsonObject
            val id = row.get("id").asString
            val image = File(input, "$id.jpg")
            val imageHash = CloudImageCropPreparer.sha256Hex(image.readBytes())
            assertEquals(row.get("sha256").asString, imageHash)
            val prepared = ImagePreprocessor.preprocessForQuickScan(image, File(output, id)).getOrThrow()
            try {
                val modes = listOf("color" to prepared.colorBitmap, "enhanced" to prepared.ocrBitmap)
                val pairs = (if (index % 2 == 0) modes else modes.reversed()).associate { (mode, bitmap) ->
                    val comparison = requireNotNull(quickScan.compareProductLayout(bitmap, focus))
                    assertNull(comparison.baseline.visibleUnitPrice)
                    assertNull(comparison.baseline.barcodeValue)
                    mode to comparison
                }
                mapOf("id" to id, "sha256" to imageHash, "expected" to row.get("expected"), "comparison" to pairs)
            } finally {
                prepared.colorBitmap.recycle()
                if (prepared.ocrBitmap !== prepared.colorBitmap) prepared.ocrBitmap.recycle()
            }
        }
        File(context.cacheDir, "gate4a2-layout-comparison.json").writeText(
            GsonBuilder().serializeNulls().create().toJson(mapOf("manifestSha256" to hash, "cases" to comparisons))
        )
    }

    @Test fun explicitComparisonOnlyRecognizesPixelsInsideSelectedProductCrop() = runBlocking {
        val ocr = object : SpatialOcrTextDetectorPort {
            override suspend fun recognizeText(bitmap: Bitmap): String = error("Expected spatial OCR")
            override suspend fun recognizeLinesWithBoxes(bitmap: Bitmap): List<OcrLineBox> {
                assertEquals(120, bitmap.width)
                assertEquals(Color.GREEN, bitmap.getPixel(0, 0))
                assertEquals(Color.GREEN, bitmap.getPixel(119, 0))
                return listOf(OcrLineBox("Bánh quy", 5, 5, 90, 30), OcrLineBox("100 g", 10, 50, 60, 70))
            }
        }
        val frame = Bitmap.createBitmap(240, 100, Bitmap.Config.ARGB_8888)
        frame.eraseColor(Color.RED)
        android.graphics.Canvas(frame).drawRect(120f, 0f, 240f, 100f, android.graphics.Paint().apply { color = Color.GREEN })
        val focus = ProductRoiEvidence(NormalizedProductRoi(0.5f, 0f, 1f, 1f),
            ProductFocusState.USER_SELECTED, null, 0, userSelected = true)
        val scanner = QuickScanEngine(ocrDetector = ocr)
        try {
            val result = requireNotNull(scanner.compareProductLayout(frame, focus))
            assertEquals("Bánh quy", result.candidate.productName)
            assertNull(result.baseline.visibleUnitPrice)
            assertNull(result.baseline.barcodeValue)
            assertNull(scanner.compareProductLayout(frame, focus.copy(state = ProductFocusState.MULTIPLE_BARCODES)))
        } finally {
            frame.recycle()
        }
    }
}
