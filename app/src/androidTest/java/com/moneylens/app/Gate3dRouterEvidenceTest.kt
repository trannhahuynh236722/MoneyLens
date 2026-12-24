package com.moneylens.app

import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonParser
import com.moneylens.app.data.smartsnap.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class Gate3dRouterEvidenceTest {
    @Test
    fun exportsLocalRouterDecisionsForFrozenCrops() = runBlocking {
        exportFrozenCrops("router-evidence.json", captureFields = false)
    }

    @Test
    fun exportsLocalBenchmarkForFrozenCrops() = runBlocking {
        exportFrozenCrops("gate3d2-local-benchmark.json", captureFields = true)
    }

    private suspend fun exportFrozenCrops(output: String, captureFields: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "gate3d-router")
        val manifest = File(root, "manifest.json")
        val manifestHash = CloudImageCropPreparer.sha256Hex(manifest.readBytes())
        assertEquals("5b46feefed0b48d1f55500d980016764336d74ab289b0fbb67309282f6e57712", manifestHash)
        val files = JsonParser.parseString(manifest.readText()).asJsonObject.getAsJsonArray("cases")
        val localMemory = ProductMemoryRepository(java.nio.file.Files.createTempDirectory(root.toPath(), "empty-memory-").toFile())
        val router = HybridRecognitionEngine(localMemory)
        val scanner = QuickScanEngine()
        val result = files.mapIndexed { index, element ->
            val row = element.asJsonObject
            val id = row.get("id").asString
            val hash = row.get("sha256").asString
            val image = File(root, "$id.jpg")
            assertEquals(hash, CloudImageCropPreparer.sha256Hex(image.readBytes()))
            val started = android.os.SystemClock.elapsedRealtime()
            val draft = scanner.runQuickScan(context, SnapDraftResult.newUuid(), "gate3d-router",
                SmartSnapScanType.PRODUCT, image.path,
                productRoi = NormalizedProductRoi(0f, 0f, 1f, 1f))
            val scanMs = android.os.SystemClock.elapsedRealtime() - started
            val prepared = ImagePreprocessor.preprocessForQuickScan(image, File(root, "$id-quality")).getOrThrow()
            val quality = prepared.quality
            prepared.colorBitmap.recycle()
            if (prepared.ocrBitmap !== prepared.colorBitmap) prepared.ocrBitmap.recycle()
            val assessed = router.assessLocal(draft, quality, emptyList())
            val rowEvidence = mutableMapOf<String, Any?>(
                "imageId" to id, "sha256" to hash, "source" to "ProductFocus/HybridRecognitionEngine",
                "decision" to assessed.cloudEligibility.name, "reason" to assessed.cloudEligibility.labelVi
            )
            if (captureFields) {
                val normalized = ProductScanParser.parsePackageSize(
                    listOfNotNull(draft.packageSize, draft.packageUnit).joinToString(" ")
                )
                rowEvidence["quickScan"] = mapOf(
                    "productName" to draft.productName,
                    "brand" to draft.productBrand,
                    "variant" to draft.productVariant,
                    "packageSize" to draft.packageSize,
                    "packageUnit" to draft.packageUnit,
                    "normalizedQuantity" to normalized?.normalizedBaseQuantity,
                    "unitFamily" to normalized?.unitFamily,
                    "categoryHint" to draft.categoryName,
                    "observedPrice" to draft.suggestedAmount.takeIf { draft.amountSource == AmountSource.VISIBLE_PRICE },
                    "suggestedAmount" to draft.suggestedAmount,
                    "confidenceState" to draft.analysisStatus.name,
                    "evidence" to draft.evidenceNotes,
                    "latencyMs" to scanMs,
                    "order" to index + 1
                )
                rowEvidence["memoryRetrieval"] = "NOT_EVALUABLE_EMPTY_GALLERY"
                rowEvidence["gemini"] = "NOT_RUN"
            }
            rowEvidence
        }
        File(root, output).writeText(com.google.gson.GsonBuilder().serializeNulls().create().toJson(mapOf(
            "manifestSha256" to manifestHash, "crops" to result, "memory" to "isolated-empty"
        )))
        assertEquals(6, result.size)
    }
}
