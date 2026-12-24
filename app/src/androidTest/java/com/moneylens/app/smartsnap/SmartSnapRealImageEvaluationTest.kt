package com.moneylens.app.smartsnap

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.smartsnap.CategoryCandidate
import com.moneylens.app.data.smartsnap.HybridRecognitionEngine
import com.moneylens.app.data.smartsnap.ImagePreprocessor
import com.moneylens.app.data.smartsnap.LiteRtProductImageEmbedder
import com.moneylens.app.data.smartsnap.LiteRtProductObjectDetector
import com.moneylens.app.data.smartsnap.ProductMemoryCache
import com.moneylens.app.data.smartsnap.ProductMemoryRepository
import com.moneylens.app.data.smartsnap.ProductVisualMemoryRepository
import com.moneylens.app.data.smartsnap.QuickScanEngine
import com.moneylens.app.data.smartsnap.SmartSnapPrivacyStorage
import com.moneylens.app.data.smartsnap.SmartSnapScanType
import com.moneylens.app.data.smartsnap.VisualMemoryRecord
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * SS-05 End-to-End Android Evaluation on MoneyLens_QA_Device (16KB page-size):
 * - Model A: LiteRtProductObjectDetector (moneylens_product_detector_v1.tflite)
 * - Model B: LiteRtProductImageEmbedder (moneylens_product_encoder_v1.tflite, 256-dim)
 * - Evaluates Real16 development regression (4 reference -> 4 memory_test + 8 unseen_to_product_memory).
 * Zero Gemini calls.
 */
@RunWith(AndroidJUnit4::class)
class SmartSnapRealImageEvaluationTest {

    private lateinit var context: Context
    private lateinit var evalWorkDir: File
    private lateinit var memoryRepo: ProductMemoryRepository
    private lateinit var visualRepo: ProductVisualMemoryRepository
    private lateinit var detector: LiteRtProductObjectDetector
    private lateinit var encoderV1: LiteRtProductImageEmbedder

    @Before
    fun setup() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        ProductMemoryCache.clearAll()
        evalWorkDir = File(context.cacheDir, "ss05_eval_${UUID.randomUUID()}").apply { mkdirs() }
        val memRoot = SmartSnapPrivacyStorage.rootDir(File(evalWorkDir, "memory"))
        memoryRepo = ProductMemoryRepository(memRoot)
        visualRepo = ProductVisualMemoryRepository(memRoot)
        detector = LiteRtProductObjectDetector(context)
        encoderV1 = LiteRtProductImageEmbedder(
            context = context,
            modelAssetPath = "moneylens_product_encoder_v1.tflite",
            modelVersion = "moneylens-product-encoder-v1-dim256",
            preprocessingVersion = "rgb-0to1-bilinear224-v1"
        )
    }

    @After
    fun teardown() {
        detector.close()
        encoderV1.close()
        ProductMemoryCache.clearAll()
        evalWorkDir.deleteRecursively()
    }

    @Test
    fun evaluateReal16ThroughMlKitAndProductMemory() = runBlocking {
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val groups = listOf("memory_test", "unseen_to_product_memory")
        val allAssets = groups.flatMap { grp ->
            testContext.assets.list("eval-images/$grp")
                ?.filter { it.endsWith(".jpg", true) || it.endsWith(".jpeg", true) || it.endsWith(".png", true) }
                ?.sorted()
                ?.map { grp to it }
                .orEmpty()
        }

        if (allAssets.isEmpty()) {
            Log.i(TAG, "PENDING_REAL_IMAGES: 0 real images staged; skipping ML Kit run.")
            return@runBlocking
        }

        val accountKey = "qa_real16_account"
        val refMeta = mapOf(
            "PM01_Bravo-Apple-Juice.jpg" to Triple("Bravo Apple Juice", "Bravo", "Apple Juice"),
            "PM02_Arla-Medium-Fat-Milk.jpg" to Triple("Sommarmjölk", null, "Medium-Fat Milk"),
            "PM03_Oatly-Oat-Milk.jpg" to Triple("Oat Drink", null, "Oat"),
            "PM04_Arla-Natural-Yoghurt.jpg" to Triple("Arla Yoghurt Naturell 1000g", "Arla", "Naturell 3%")
        )

        refMeta.entries.forEachIndexed { index, (fileName, triple) ->
            val (pName, brand, variant) = triple
            val pkgSize = if (fileName.startsWith("PM04")) "1000g" else null
            val pkgUnit = if (fileName.startsWith("PM04")) "g" else null
            val entry = memoryRepo.learnConfirmedPurchase(
                transactionId = (index + 1).toLong(),
                accountKey = accountKey,
                productName = pName,
                confirmedPrice = 35_000L,
                brand = brand,
                variant = variant,
                packageSize = pkgSize,
                packageUnit = pkgUnit,
                categoryId = 1L,
                categoryName = "Ăn uống"
            )
            val refFile = File(evalWorkDir, "ref_$fileName")
            testContext.assets.open("eval-images/reference/$fileName").use { input ->
                refFile.outputStream().use { output -> input.copyTo(output) }
            }
            val bmp = BitmapFactory.decodeFile(refFile.absolutePath)
            val vec = if (bmp != null) {
                try {
                    val dets = detector.detectProducts(bmp)
                    val topRoi = dets.firstOrNull()?.boundingBox
                    encoderV1.embed(bmp, topRoi)
                } finally {
                    bmp.recycle()
                }
            } else null
            assertTrue("Encoder V1 failed on reference $fileName: ${encoderV1.lastDiagnostic}", vec != null)
            if (entry != null && vec != null) {
                visualRepo.saveEmbedding(
                    VisualMemoryRecord(
                        memoryId = entry.memoryId,
                        accountKey = accountKey,
                        productName = pName,
                        brand = brand,
                        variant = variant,
                        packageSize = pkgSize,
                        modelVersion = vec.modelVersion,
                        preprocessingVersion = vec.preprocessingVersion,
                        vector = vec.values,
                        updatedAtIso = "2026-12-07T00:18:00"
                    )
                )
            }
        }

        val quickScan = QuickScanEngine()
        val hybridEngine = HybridRecognitionEngine(memoryRepo, visualRepo, encoderV1)
        val categories = listOf(
            CategoryCandidate(1L, "Ăn uống"),
            CategoryCandidate(2L, "Mua sắm"),
            CategoryCandidate(3L, "Gia dụng")
        )

        for ((grp, fileName) in allAssets) {
            val localFile = File(evalWorkDir, "${grp}_$fileName")
            testContext.assets.open("eval-images/$grp/$fileName").use { input ->
                localFile.outputStream().use { output -> input.copyTo(output) }
            }

            val queryBmp = BitmapFactory.decodeFile(localFile.absolutePath)!!
            val detStart = System.nanoTime()
            val detections = detector.detectProducts(queryBmp)
            val detMs = (System.nanoTime() - detStart) / 1_000_000L
            val topRoi = detections.firstOrNull()?.boundingBox

            val prepResult = ImagePreprocessor.preprocessForQuickScan(localFile, evalWorkDir)
            assertTrue("ImagePreprocessor failed for $grp/$fileName", prepResult.isSuccess)
            val prepped = prepResult.getOrThrow()

            val quickStart = System.nanoTime()
            val quickDraft = quickScan.runQuickScan(
                context = context,
                draftUuid = UUID.randomUUID().toString(),
                accountKey = accountKey,
                scanType = SmartSnapScanType.PRODUCT,
                originalImagePath = localFile.absolutePath,
                availableCategories = categories,
                productRoi = topRoi
            )
            val quickMs = (System.nanoTime() - quickStart) / 1_000_000L

            val assessment = hybridEngine.assessLocal(
                quickDraft = quickDraft,
                quality = prepped.quality,
                availableCategories = categories
            )

            val queryVec = try {
                encoderV1.embed(queryBmp, topRoi)
            } finally {
                queryBmp.recycle()
            }
            assertTrue("Encoder V1 failed on $fileName: ${encoderV1.lastDiagnostic}", queryVec != null)
            val visualHits = visualRepo.findTopCandidates(accountKey, queryVec!!, topK = 3)
            val top1 = visualHits.getOrNull(0)
            val top2 = visualHits.getOrNull(1)
            val margin = if (top1 != null && top2 != null) (top1.cosineSimilarity - top2.cosineSimilarity).toDouble() else 0.0

            val itemJson = JSONObject().apply {
                put("group", grp)
                put("file", fileName)
                put("detectorMs", detMs)
                put("detectedBoxes", detections.size)
                put("topBoxScore", detections.firstOrNull()?.detectionScore?.toDouble() ?: JSONObject.NULL)
                put("quickScanMs", quickMs)
                put("quickProductName", quickDraft.productName ?: JSONObject.NULL)
                put("memoryOutcome", assessment.memoryOutcome::class.simpleName ?: "Unknown")
                put("embedDim", queryVec.values.size)
                put("embedMs", queryVec.inferenceMs)
                put("visualTop1Name", top1?.record?.productName ?: JSONObject.NULL)
                put("visualTop1Cosine", top1?.cosineSimilarity?.toDouble() ?: JSONObject.NULL)
                put("visualTop1Top2Margin", margin)
                put("visualTop3", JSONArray(visualHits.map { "${it.record.productName}:${"%.3f".format(it.cosineSimilarity)}" }))
            }
            Log.i(TAG, "SS05_RESULT=${itemJson}")
        }
        Log.i(TAG, "SS05_DETECTOR_SPEC=${detector.lastDiagnostic}")
        Log.i(TAG, "SS05_ENCODER_SPEC=${encoderV1.lastDiagnostic}")
    }

    companion object {
        private const val TAG = "SS03V23EvalRunner"
    }
}
