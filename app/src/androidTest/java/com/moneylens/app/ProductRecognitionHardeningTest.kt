package com.moneylens.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.GsonBuilder
import com.moneylens.app.data.smartsnap.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProductRecognitionHardeningTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val account = "ss06-product-qa"

    @Test fun theSameCropReachesEveryPortAndRescanInvalidatesEvidence(): Unit = runBlocking {
        val image = File(context.cacheDir, "ss06-roi-ports.png")
        val bitmap = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        for (x in 0 until 200) for (y in 0 until 300) bitmap.setPixel(x, y, Color.BLACK)
        image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val dimensions = java.util.concurrent.ConcurrentLinkedQueue<Pair<Int, Int>>()
        fun isRight(crop: Bitmap): Boolean {
            dimensions.add(crop.width to crop.height)
            return Color.red(crop.getPixel(crop.width / 2, crop.height / 2)) > 127
        }
        val left = NormalizedProductRoi(0f, 0f, 0.495f, 1f)
        val right = NormalizedProductRoi(0.505f, 0f, 1f, 1f)
        val engine = QuickScanEngine(
            ocrDetector = OcrTextDetectorPort { if (isRight(it)) "CHIN HOUSE\nHOA DON\nTong cong: 27.000" else "" },
            barcodeDetector = BarcodeDetectorPort { if (isRight(it)) listOf(BarcodeCandidate("8931234567890", "EAN_13")) else emptyList() },
            imageLabelDetector = ImageLabelDetectorPort { isRight(it); listOf(ImageLabelCandidate("Food", .9f)) },
            productDetector = object : ProductObjectDetectorPort {
                override val detectorVersion = "qa-test"
                override suspend fun detectProducts(bitmap: Bitmap) =
                    listOf(DetectedProductObject("left", left, .9f), DetectedProductObject("right", right, .8f))
            },
            productEmbedder = object : ProductImageEmbedderPort {
                override val modelVersion = "qa-test"
                override val preprocessingVersion = "qa-pixels"
                override suspend fun embed(bitmap: Bitmap, roi: NormalizedProductRoi?): ImageEmbeddingVector {
                    assertFalse(isRight(bitmap))
                    return ImageEmbeddingVector(floatArrayOf(1f, 0f), modelVersion, preprocessingVersion, 0)
                }
            }
        )
        suspend fun scan(roi: NormalizedProductRoi?) = engine.runQuickScan(
            context, SnapDraftResult.newUuid(), account, SmartSnapScanType.PRODUCT, image.path, productRoi = roi
        )
        assertEquals(ProductFocusState.MULTIPLE_OBJECTS, scan(null).productFocus?.state)
        assertTrue(dimensions.isEmpty())
        val clean = scan(left)
        assertEquals(4, dimensions.size)
        assertTrue(dimensions.all { it.first in 197..199 && it.second == 300 })
        assertNull(clean.suggestedAmount)
        assertNull(clean.barcodeValue)
        assertNull(clean.productName)
        assertNotEquals(BuddyState.RECOGNIZED_SUCCESS, clean.buddyState)
        val contaminated = scan(right)
        assertEquals(ProductFocusState.RECEIPT_TEXT, contaminated.productFocus?.state)
        assertNull(contaminated.barcodeValue)
        assertNull(contaminated.suggestedAmount)
        assertTrue(contaminated.rawOcrPreview.isBlank())
        val merged = PriceIntelligenceEngine.mergePreservingUserEdits(
            clean.copy(extractedTitle = "QA chỉnh tay", userEditedFields = setOf(SmartSnapEditableField.TITLE)),
            contaminated
        )
        assertEquals("QA chỉnh tay", merged.extractedTitle)
        assertEquals(right, merged.productFocus?.roi)
        assertNull(merged.suggestedAmount)
        assertTrue(image.isFile)
    }

    @Test fun compareReal16EncodersAndReplayApprovedProductPhotos(): Unit = runBlocking {
        val source = instrumentation.context.assets
        val detector = LiteRtProductObjectDetector(context)
        val mobile = LiteRtProductImageEmbedder(context)
        val custom = LiteRtProductImageEmbedder(context, "moneylens_product_encoder_v1.tflite", "moneylens-product-encoder-v1-dim256")
        val work = File(context.filesDir, "ss06-product-evidence").apply { mkdirs() }
        val gson = GsonBuilder().setPrettyPrinting().create()
        data class Encoded(val key: String, val vector: ImageEmbeddingVector?)

        try {
            for (encoder in listOf(mobile, custom)) {
                suspend fun vectors(group: String): List<Encoded> = source.list("eval-images/$group").orEmpty()
                    .filter { it.endsWith(".jpg") }.sorted().map { name ->
                        val bitmap = source.open("eval-images/$group/$name").use(BitmapFactory::decodeStream)
                        val vector = try {
                            val roi = detector.detectProducts(bitmap).singleOrNull()?.boundingBox
                            encoder.embed(bitmap, roi)
                        } finally {
                            bitmap.recycle()
                        }
                        Encoded(name.substringBefore('_'), vector)
                    }
                val gallery = vectors("reference")
                val queries = vectors("memory_test")
                val unseen = vectors("unseen_to_product_memory")
                assertEquals(4, gallery.size)
                assertEquals(4, queries.size)
                assertEquals(8, unseen.size)
                assertTrue((gallery + queries + unseen).all { it.vector != null })
                val memory = ProductVisualMemoryRepository(File(work, encoder.modelVersion))
                for (entry in gallery) {
                    val vector = requireNotNull(entry.vector)
                    memory.saveEmbedding(VisualMemoryRecord(
                        entry.key, account, entry.key, null, null, null, vector.modelVersion,
                        vector.preprocessingVersion, vector.values, ""
                    ))
                }
                val rankings = (queries + unseen).associate { query ->
                    query.key to memory.findTopCandidates(account, requireNotNull(query.vector))
                }
                val top1 = queries.count { rankings.getValue(it.key).firstOrNull()?.record?.memoryId == it.key }
                val top3 = queries.count { q -> rankings.getValue(q.key).any { it.record.memoryId == q.key } }
                val forcedFalse = unseen.count { rankings.getValue(it.key).isNotEmpty() }
                val autoAccepted = unseen.count { q -> rankings.getValue(q.key).any { !it.requiresUserConfirmation } }
                val sample = requireNotNull(queries.first().vector)
                assertTrue(memory.findTopCandidates("another-account", sample).isEmpty())
                assertTrue(memory.findTopCandidates(account, sample.copy(modelVersion = "other-model")).isEmpty())
                assertTrue(memory.findTopCandidates(account, sample.copy(preprocessingVersion = "other-preprocessing")).isEmpty())
                assertTrue(memory.findTopCandidates(account, sample.copy(values = floatArrayOf(1f))).isEmpty())
                assertEquals(0, autoAccepted)
                val meta = mapOf(
                    "model" to encoder.modelVersion, "preprocessing" to encoder.preprocessingVersion,
                    "tensor" to encoder.tensorSpec, "top1" to top1, "top3" to top3,
                    "forcedFalseMatches" to forcedFalse, "acceptedFalseMatches" to autoAccepted,
                    "ranking" to rankings.mapValues { (_, candidates) ->
                        candidates.map { listOf(it.record.memoryId, it.cosineSimilarity) }
                    }
                )
                File(work, "${encoder.modelVersion}.json").writeText(gson.toJson(meta))
                instrumentation.sendStatus(2, Bundle().apply {
                    putString("stream", "${encoder.modelVersion}: ${encoder.lastDiagnostic}; Top-1 $top1/4, Top-3 $top3/4, forced nearest on unseen $forcedFalse/8, automatic $autoAccepted/8\n")
                })
            }

            val photos = source.list("eval-images/memory_test").orEmpty().filter { it.endsWith(".jpg") }.sorted()
                .map { name ->
                    File(work, name).apply {
                        source.open("eval-images/memory_test/$name").use { input -> outputStream().use(input::copyTo) }
                    }
                } + (2..3).map { File(context.filesDir, "ss06-replay-$it.png") }.filter(File::isFile)
            val scans = photos.associate { file ->
                val draft = QuickScanEngine().runQuickScan(
                    context, SnapDraftResult.newUuid(), account, SmartSnapScanType.PRODUCT, file.path
                )
                val focus = requireNotNull(draft.productFocus)
                if (focus.roi == null || focus.state == ProductFocusState.RECEIPT_TEXT) {
                    assertNull(draft.barcodeValue)
                    assertNull(draft.suggestedAmount)
                }
                file.name to draft
            }
            val bravo = photos.first { it.name.startsWith("PM01_") }
            // QA-selected rectangle on the foreground label; deliberately excludes adjacent products and shelf tags.
            val manual = QuickScanEngine().runQuickScan(
                context, SnapDraftResult.newUuid(), account, SmartSnapScanType.PRODUCT, bravo.path,
                productRoi = NormalizedProductRoi(0.30f, 0.14f, 0.61f, 0.47f)
            )
            assertEquals(ProductFocusState.USER_SELECTED, manual.productFocus?.state)
            assertEquals(mobile.modelVersion, manual.productFocus?.embeddingModelVersion)
            assertEquals(1024, manual.productFocus?.embeddingDimension)
            val foregroundBrandRead = manual.rawOcrPreview.contains("Bravo", ignoreCase = true)
            assertNull(manual.suggestedAmount)
            assertNotEquals(BuddyState.RECOGNIZED_SUCCESS, manual.buddyState)
            File(work, "product-photos.json").writeText(gson.toJson(scans + ("manual-PM01" to manual)))
            instrumentation.sendStatus(2, Bundle().apply {
                putString("stream", "Manual PM01: foreground Bravo read=$foregroundBrandRead, MobileNet 1024, price blank, ${manual.diagnostics?.totalMs} ms\n")
            })
            instrumentation.sendStatus(2, Bundle().apply {
                putString("stream", scans.entries.joinToString("\n", postfix = "\n") { (name, draft) ->
                    "$name: ${draft.productFocus?.state}, n=${draft.productFocus?.candidateCount}, model=${draft.productFocus?.embeddingModelVersion}, amount=${draft.suggestedAmount}, status=${draft.analysisStatus}, ms=${draft.diagnostics?.totalMs}"
                })
            })
        } finally {
            detector.close()
            mobile.close()
            custom.close()
        }
    }
}
