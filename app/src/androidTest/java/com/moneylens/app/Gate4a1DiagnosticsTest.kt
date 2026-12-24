package com.moneylens.app

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.moneylens.app.data.smartsnap.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class Gate4a1DiagnosticsTest {
    @Test
    fun inspectFrozenRegressionCrops() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixtures = File(context.cacheDir, "gate3d-router")
        val manifest = File(fixtures, "manifest.json").readBytes()
        val digest = CloudImageCropPreparer.sha256Hex(manifest)
        assertEquals("5b46feefed0b48d1f55500d980016764336d74ab289b0fbb67309282f6e57712", digest)
        val output = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "gate4a1-").toFile()
        val account = "gate4a1-" + java.util.UUID.randomUUID()
        val memory = ProductMemoryRepository(File(output, "memory").apply { mkdirs() })
        val router = HybridRecognitionEngine(memory)
        val roi = NormalizedProductRoi(0f, 0f, 1f, 1f)
        val scanner = QuickScanEngine()
        val cases = JsonParser.parseString(manifest.toString(Charsets.UTF_8)).asJsonObject.getAsJsonArray("cases")
        val runs = cases.map { it.asJsonObject }
        val profile = (runs + List(5) { runs.first() }).mapIndexed { index, row ->
            val id = row.get("id").asString
            val image = File(fixtures, "$id.jpg")
            val hash = CloudImageCropPreparer.sha256Hex(image.readBytes())
            assertEquals(row.get("sha256").asString, hash)
            val start = SystemClock.elapsedRealtimeNanos()
            val draft = scanner.runQuickScan(context, SnapDraftResult.newUuid(), account,
                SmartSnapScanType.PRODUCT, image.path, productRoi = roi)
            val wall = msSince(start)
            assertNull(draft.suggestedAmount)
            mapOf("imageId" to id, "sha256" to hash, "order" to index + 1, "wallMs" to wall,
                "pipeline" to draft.diagnostics, "focus" to draft.productFocus,
                "name" to draft.productName, "brand" to draft.productBrand, "variant" to draft.productVariant,
                "size" to draft.packageSize, "unit" to draft.packageUnit, "amount" to draft.suggestedAmount,
                "status" to draft.analysisStatus.name, "rawOcr" to draft.productRawOcr, "evidence" to draft.evidenceNotes,
                "draft" to draft)
        }
        val details = runs.mapIndexed { index, row ->
            val id = row.get("id").asString
            val image = File(fixtures, "$id.jpg")
            val prep = ImagePreprocessor.preprocessForQuickScan(image, File(output, "$id-prep")).getOrThrow()
            val decodeStart = SystemClock.elapsedRealtimeNanos()
            val decoded = requireNotNull(BitmapFactory.decodeFile(image.path))
            val decodeMs = msSince(decodeStart)
            val exifStart = SystemClock.elapsedRealtimeNanos()
            val rotation = ImagePreprocessor.readExifRotationDegrees(image)
            val exifMs = msSince(exifStart)
            val resizeStart = SystemClock.elapsedRealtimeNanos()
            val oriented = ImagePreprocessor.applyRotationAndBound(decoded, rotation, 1600)
            val resizeMs = msSince(resizeStart)
            val contrastStart = SystemClock.elapsedRealtimeNanos()
            val contrast = ImagePreprocessor.enhanceContrastForOcr(oriented)
            val contrastMs = msSince(contrastStart)
            contrast.recycle()
            if (oriented !== decoded) oriented.recycle()
            decoded.recycle()
            val ocrInitStart = SystemClock.elapsedRealtimeNanos()
            val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val ocrClientMs = msSince(ocrInitStart)
            val ocr = try {
                val inputs = if (index % 2 == 0) listOf("color" to prep.colorBitmap, "preprocessed" to prep.ocrBitmap)
                    else listOf("preprocessed" to prep.ocrBitmap, "color" to prep.colorBitmap)
                inputs.associate { (kind, bitmap) ->
                    val start = SystemClock.elapsedRealtimeNanos()
                    val blocks = suspendCancellableCoroutine<com.google.mlkit.vision.text.Text> { continuation ->
                        client.process(InputImage.fromBitmap(bitmap, 0))
                            .addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
                            .addOnFailureListener { if (continuation.isActive) continuation.resumeWithException(it) }
                    }
                    val processMs = msSince(start)
                    val lines = blocks.textBlocks.flatMap { block -> block.lines.mapNotNull { line ->
                        line.boundingBox?.let { OcrLineBox(line.text, it.left, it.top, it.right, it.bottom) }
                    } }
                    val ordered = lines.sortedWith(compareBy({ it.top / 18 }, { it.left })).map { it.text }
                    val parserStart = SystemClock.elapsedRealtimeNanos()
                    val parsed = ProductScanParser.parse(emptyList(), ordered.joinToString("\n"), emptyList())
                    val parserMs = msSince(parserStart)
                    val candidates = ordered.map { line ->
                        val candidate = ProductScanParser.parse(emptyList(), line, emptyList())
                        mapOf("line" to line, "titleCandidate" to candidate.productName,
                            "knownBrand" to ProductScanParser.detectBrand(line), "knownVariant" to candidate.variant)
                    }
                    mapOf("kind" to kind, "width" to bitmap.width, "height" to bitmap.height, "raw" to blocks.text,
                        "boxes" to lines, "quickScanOrder" to ordered, "parser" to parsed,
                        "lineCandidates" to candidates, "ocrProcessMs" to processMs, "parserMs" to parserMs)
                        .let { kind to it }
                }
            } finally {
                client.close()
            }
            val detector = LiteRtProductObjectDetector(context)
            val detectorStart = SystemClock.elapsedRealtimeNanos()
            val detections = try { detector.detectProducts(prep.colorBitmap) } finally { detector.close() }
            val detectorTotal = msSince(detectorStart)
            val detectedFocus = selectProductFocus(null, detections, detector.detectorVersion)
            val detectorRoiOcr = detectedFocus.roi?.let { detectedRoi ->
                val crop = cropProductPixels(prep.ocrBitmap, detectedRoi)
                try { MlKitOcrTextDetector.recognizeLinesWithBoxes(crop) }
                finally { if (crop !== prep.ocrBitmap) crop.recycle() }
            }
            val encoderStart = SystemClock.elapsedRealtimeNanos()
            val encoder = LiteRtProductImageEmbedder(context)
            val encoderCreateMs = msSince(encoderStart)
            val embedStart = SystemClock.elapsedRealtimeNanos()
            val embedding = try { encoder.embed(prep.colorBitmap) } finally { encoder.close() }
            val embedMs = msSince(embedStart)
            val draft = profile[index].getValue("draft") as SnapDraftResult
            val memoryStart = SystemClock.elapsedRealtimeNanos()
            val memoryResult = memory.matchProduct(account, draft.barcodeValue, draft.productName,
                draft.productBrand, draft.productVariant, draft.packageSize)
            val memoryMs = msSince(memoryStart)
            val routerStart = SystemClock.elapsedRealtimeNanos()
            val assessment = router.assessLocal(draft, prep.quality, emptyList())
            val routerMs = msSince(routerStart)
            prep.colorBitmap.recycle()
            if (prep.ocrBitmap !== prep.colorBitmap) prep.ocrBitmap.recycle()
            mapOf("imageId" to id, "ocr" to ocr, "orientationDegrees" to rotation,
                "decodeMs" to decodeMs, "exifMs" to exifMs, "orientationResizeMs" to resizeMs,
                "contrastMs" to contrastMs, "preprocessMs" to prep.durationMs,
                "ocrClientCreationMs" to ocrClientMs, "detectorInitMs" to detector.lastInitMs,
                "detectorTotalMs" to detectorTotal, "automaticFocus" to detectedFocus,
                "detectorRoiOcr" to detectorRoiOcr, "encoderObjectCreationMs" to encoderCreateMs,
                "embeddingIncludingLazyInitMs" to embedMs, "embeddingDimension" to embedding?.values?.size,
                "memoryLookupMs" to memoryMs, "memoryOutcome" to memoryResult.toString(),
                "routerIncludingMemoryMs" to routerMs, "decision" to assessment.cloudEligibility.name)
        }
        val gson = GsonBuilder().serializeNulls().create()
        val result = gson.toJson(mapOf("manifestSha256" to digest, "mode" to "OFFLINE_REGRESSION",
            "profile" to profile.map { it - "draft" }, "details" to details))
        File(context.cacheDir, "gate4a1-diagnostics.json").writeText(result)
        assertEquals(0, memory.listEntries(account).size)
    }

    @Test
    fun profileSerialReuseOnFixedFixture() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.cacheDir, "gate3d-router/QA01.jpg")
        assertEquals("412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378",
            CloudImageCropPreparer.sha256Hex(source.readBytes()))
        val prep = ImagePreprocessor.preprocessForQuickScan(source,
            java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "gate4a1-reuse-").toFile()).getOrThrow()
        val input = InputImage.fromBitmap(prep.ocrBitmap, 0)
        val reusedOcr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val reusedDetector = LiteRtProductObjectDetector(context)
        val reusedEncoder = LiteRtProductImageEmbedder(context)
        suspend fun recognition(client: com.google.mlkit.vision.text.TextRecognizer): String =
            suspendCancellableCoroutine { continuation ->
                client.process(input)
                    .addOnSuccessListener { if (continuation.isActive) continuation.resume(it.text) }
                    .addOnFailureListener { if (continuation.isActive) continuation.resumeWithException(it) }
            }
        try {
            val anchorText = recognition(reusedOcr)
            val anchorBoxes = reusedDetector.detectProducts(prep.colorBitmap)
            val anchorVector = requireNotNull(reusedEncoder.embed(prep.colorBitmap))
            val rows = List(5) { index ->
                (if (index % 2 == 0) listOf("fresh", "reused") else listOf("reused", "fresh")).associateWith { mode ->
                    val fresh = mode == "fresh"
                    val clientStart = SystemClock.elapsedRealtimeNanos()
                    val client = if (fresh) TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) else reusedOcr
                    val clientMs = msSince(clientStart)
                    val detector = if (fresh) LiteRtProductObjectDetector(context) else reusedDetector
                    val encoder = if (fresh) LiteRtProductImageEmbedder(context) else reusedEncoder
                    try {
                        val ocrStart = SystemClock.elapsedRealtimeNanos()
                        val ocrText = recognition(client)
                        val ocrMs = msSince(ocrStart)
                        val detectorStart = SystemClock.elapsedRealtimeNanos()
                        val detections = detector.detectProducts(prep.colorBitmap)
                        val detectorMs = msSince(detectorStart)
                        val encoderStart = SystemClock.elapsedRealtimeNanos()
                        val vector = requireNotNull(encoder.embed(prep.colorBitmap))
                        val encoderMs = msSince(encoderStart)
                        assertEquals(anchorText, ocrText)
                        assertEquals(anchorBoxes.size, detections.size)
                        assertEquals(anchorVector.values.size, vector.values.size)
                        mapOf("ocrClientMs" to clientMs, "ocrProcessMs" to ocrMs,
                            "detectorTotalMs" to detectorMs, "detectorInitMs" to if (fresh) detector.lastInitMs else 0L,
                            "encoderTotalMs" to encoderMs, "encoderInitMs" to if (fresh) encoder.tensorSpec?.modelInitMs else 0L)
                    } finally {
                        if (fresh) {
                            client.close()
                            detector.close()
                            encoder.close()
                        }
                    }
                }
            }
            File(context.cacheDir, "gate4a1-reuse.json").writeText(GsonBuilder().serializeNulls().create().toJson(
                mapOf("imageId" to "QA01", "comparison" to "paired_serial_after_shared_warmup", "samples" to rows)))
        } finally {
            reusedOcr.close()
            reusedDetector.close()
            reusedEncoder.close()
            prep.colorBitmap.recycle()
            if (prep.ocrBitmap !== prep.colorBitmap) prep.ocrBitmap.recycle()
        }
    }

    private fun msSince(start: Long): Double = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0
}
