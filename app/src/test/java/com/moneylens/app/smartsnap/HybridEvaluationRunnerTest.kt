package com.moneylens.app.smartsnap

import com.google.gson.Gson
import com.moneylens.app.data.smartsnap.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class HybridEvaluationRunnerTest {

    private data class ManifestRoot(
        val manifestVersion: String,
        val privacyAttestation: String,
        val seedPurchases: List<ManifestSeedPurchase>,
        val cases: List<ManifestCase>
    )

    private data class ManifestSeedPurchase(
        val productName: String,
        val confirmedPrice: Long,
        val barcodeValue: String?,
        val brand: String?,
        val variant: String?,
        val packageSize: String?,
        val merchantName: String?,
        val purchasedDateLabel: String?
    )

    private data class ManifestCase(
        val caseId: String,
        val description: String,
        val cohort: EvaluationCohort,
        val tags: List<String>,
        val rawOcrText: String,
        val barcodes: List<BarcodeCandidate>,
        val imageLabels: List<ImageLabelCandidate>,
        val expectedProductTokens: List<String>,
        val expectedSize: String?,
        val expectedPrice: Long?,
        val expectedSkipCloudWhenMemoryPresent: Boolean,
        val simulatedContractOutput: GeminiStructuredOutputDto?
    )

    private lateinit var tempRoot: File
    private lateinit var memoryRepo: ProductMemoryRepository

    private val categories = listOf(
        CategoryCandidate(1L, "Ăn uống", "food"),
        CategoryCandidate(2L, "Mua sắm", "bag")
    )

    private val clearQuality = ImageQualityAssessment(
        isAcceptable = true,
        isBlurry = false,
        isTooDark = false,
        isTooBright = false,
        sharpnessScore = 175.0,
        averageLuma = 140.0,
        width = 1200,
        height = 1600,
        reasonVi = null
    )

    @Before
    fun setup() {
        ProductMemoryCache.clearAll()
        tempRoot = Files.createTempDirectory("hybrid_eval_test_").toFile()
        memoryRepo = ProductMemoryRepository(SmartSnapPrivacyStorage.rootDir(File(tempRoot, "files").apply { mkdirs() }))
    }

    @After
    fun teardown() {
        ProductMemoryCache.clearAll()
        tempRoot.deleteRecursively()
    }

    private fun loadCuratedManifest(): Pair<ManifestRoot, List<HybridEvaluationCase>> {
        val candidates = listOf(
            File("../docs/evaluation/ss03-v2-1-product-eval-manifest.json"),
            File("docs/evaluation/ss03-v2-1-product-eval-manifest.json")
        )
        val manifestFile = candidates.firstOrNull { it.isFile }
            ?: error("Curated manifest not found in ../docs/evaluation or docs/evaluation")
        val root = Gson().fromJson(manifestFile.readText(), ManifestRoot::class.java)
        val cases = root.cases.map { c ->
            HybridEvaluationCase(
                caseId = c.caseId,
                description = c.description,
                cohort = c.cohort,
                isRepeatMemoryCase = c.cohort == EvaluationCohort.KNOWN_IN_MEMORY,
                rawOcrText = c.rawOcrText,
                barcodes = c.barcodes,
                imageLabels = c.imageLabels,
                quality = clearQuality,
                expectedProductTokens = c.expectedProductTokens,
                expectedSize = c.expectedSize,
                expectedPrice = c.expectedPrice,
                expectedSkipCloudWhenMemoryPresent = c.expectedSkipCloudWhenMemoryPresent,
                simulatedContractOutput = c.simulatedContractOutput
            )
        }
        return root to cases
    }

    private suspend fun seedMemoryFromManifest(root: ManifestRoot) {
        for ((index, seed) in root.seedPurchases.withIndex()) {
            memoryRepo.learnConfirmedPurchase(
                transactionId = (index + 1).toLong(),
                accountKey = "user_42",
                productName = seed.productName,
                confirmedPrice = seed.confirmedPrice,
                barcodeValue = seed.barcodeValue,
                brand = seed.brand,
                variant = seed.variant,
                packageSize = seed.packageSize,
                merchantName = seed.merchantName,
                purchasedDateLabel = seed.purchasedDateLabel
            )
        }
    }

    @Test
    fun `24-case manifest defaults to PENDING_REAL_PROVIDER for Gemini modes without fake accuracy`() = runBlocking {
        val (root, cases) = loadCuratedManifest()
        assertEquals("PUBLIC_NON_SENSITIVE_RETAIL_PRODUCTS_ONLY_NO_PII_NO_RECEIPTS", root.privacyAttestation)
        assertEquals(24, cases.size)
        assertEquals(8, cases.count { it.cohort == EvaluationCohort.KNOWN_IN_MEMORY })
        assertEquals(16, cases.count { it.cohort == EvaluationCohort.UNSEEN_NEW_PRODUCT })
        seedMemoryFromManifest(root)

        val pendingByModel = mutableMapOf<String, MutableList<String>>()
        val summaries = HybridEvaluationRunner.evaluateSuite(
            accountKey = "user_42",
            cases = cases,
            availableCategories = categories,
            memoryRepository = memoryRepo,
            cloudAdapter = CloudEvaluationAdapter { model, case ->
                pendingByModel.getOrPut(model) { mutableListOf() }.add(case.caseId)
                PendingRealGeminiEvaluationAdapter.analyze(model, case)
            }
        )
        // Clear OCR and price alone do not identify an unseen fixture under local routing.
        val expectedPending = cases.filter { it.cohort == EvaluationCohort.UNSEEN_NEW_PRODUCT }.map { it.caseId }
        assertEquals(expectedPending.size, expectedPending.toSet().size)
        for (model in listOf("gemini-3.5-flash-lite", "gemini-3.8-flash")) {
            assertEquals("$model offline pending membership and order", expectedPending, pendingByModel[model])
        }
        assertEquals(4, summaries.size)

        val quickOnly = summaries.first { it.mode == EvaluationPipelineMode.QUICK_SCAN_ONLY }
        val plusMemory = summaries.first { it.mode == EvaluationPipelineMode.QUICK_SCAN_PLUS_PRODUCT_MEMORY }
        val flashLite = summaries.first { it.mode == EvaluationPipelineMode.HYBRID_GEMINI_FLASH_LITE }
        val flash38 = summaries.first { it.mode == EvaluationPipelineMode.HYBRID_GEMINI_FLASH }

        assertEquals(CloudEvalExecutionType.LOCAL_DETERMINISTIC, quickOnly.executionType)
        assertEquals(CloudEvalExecutionType.LOCAL_DETERMINISTIC, plusMemory.executionType)
        assertTrue(plusMemory.exactProductMatchedCount > quickOnly.exactProductMatchedCount)
        assertTrue(plusMemory.usablePriceCount > quickOnly.usablePriceCount)
        assertEquals(8, plusMemory.cloudCallsAvoidedOnMemoryHits)

        // Gemini pipelines MUST remain marked PENDING_REAL_PROVIDER (never faked)
        assertEquals(CloudEvalExecutionType.PENDING_REAL_PROVIDER, flashLite.executionType)
        assertEquals("gemini-3.5-flash-lite", flashLite.modelName)
        assertEquals(0, flashLite.cloudCallsDispatched)
        assertEquals(expectedPending.size, flashLite.cloudCallsPendingRealProvider)
        assertEquals(8, flashLite.cloudCallsAvoidedOnMemoryHits)

        assertEquals(CloudEvalExecutionType.PENDING_REAL_PROVIDER, flash38.executionType)
        assertEquals("gemini-3.8-flash", flash38.modelName)
        assertEquals(0, flash38.cloudCallsDispatched)
        assertEquals(expectedPending.size, flash38.cloudCallsPendingRealProvider)
        assertEquals(8, flash38.cloudCallsAvoidedOnMemoryHits)
    }

    @Test
    fun `explicit simulated contract adapter verifies 4-pipeline fusion mechanics without claiming Gemini accuracy`() = runBlocking {
        val (root, cases) = loadCuratedManifest()
        seedMemoryFromManifest(root)

        val summaries = HybridEvaluationRunner.evaluateSuite(
            accountKey = "user_42",
            cases = cases,
            availableCategories = categories,
            memoryRepository = memoryRepo,
            cloudAdapter = SimulatedHarnessContractAdapter(),
            cloudExecutionType = CloudEvalExecutionType.SIMULATED_HARNESS_CONTRACT_CHECK
        )

        val flashLite = summaries.first { it.mode == EvaluationPipelineMode.HYBRID_GEMINI_FLASH_LITE }
        val flash38 = summaries.first { it.mode == EvaluationPipelineMode.HYBRID_GEMINI_FLASH }

        assertEquals(CloudEvalExecutionType.SIMULATED_HARNESS_CONTRACT_CHECK, flashLite.executionType)
        assertEquals(CloudEvalExecutionType.SIMULATED_HARNESS_CONTRACT_CHECK, flash38.executionType)
        assertEquals(24, flashLite.exactProductMatchedCount)
        assertEquals(24, flashLite.variantOrSizeMatchedCount)
        assertEquals(24, flashLite.usablePriceCount)
        assertEquals(14, flashLite.cloudCallsDispatched)
        assertEquals(8, flashLite.cloudCallsAvoidedOnMemoryHits)
        assertTrue(flashLite.disclaimerVi.contains("KHÔNG PHẢI ĐỘ CHÍNH XÁC GEMINI THẬT"))
    }
}
