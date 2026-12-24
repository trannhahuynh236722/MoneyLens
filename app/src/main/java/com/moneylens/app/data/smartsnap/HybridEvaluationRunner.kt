package com.moneylens.app.data.smartsnap

import java.time.LocalDateTime

enum class EvaluationPipelineMode(val modelName: String?) {
    QUICK_SCAN_ONLY(null),
    QUICK_SCAN_PLUS_PRODUCT_MEMORY(null),
    HYBRID_GEMINI_FLASH_LITE("gemini-3.5-flash-lite"),
    HYBRID_GEMINI_FLASH("gemini-3.8-flash")
}

enum class EvaluationCohort {
    KNOWN_IN_MEMORY,
    UNSEEN_NEW_PRODUCT
}

enum class CloudEvalExecutionType {
    LOCAL_DETERMINISTIC,
    PENDING_REAL_PROVIDER,
    REAL_GEMINI_API,
    SIMULATED_HARNESS_CONTRACT_CHECK
}

sealed interface CloudEvaluationStepResult {
    data class Completed(
        val output: GeminiStructuredOutputDto,
        val providerType: String = "GEMINI"
    ) : CloudEvaluationStepResult

    data class PendingRealProvider(val reason: String) : CloudEvaluationStepResult
}

fun interface CloudEvaluationAdapter {
    suspend fun analyze(modelName: String, evalCase: HybridEvaluationCase): CloudEvaluationStepResult
}

/**
 * Default safe adapter when real Gemini API is not enabled: marks Hybrid Gemini pipelines
 * as PENDING_REAL_PROVIDER and NEVER pretends fake/stub outputs are real Gemini accuracy.
 */
object PendingRealGeminiEvaluationAdapter : CloudEvaluationAdapter {
    override suspend fun analyze(modelName: String, evalCase: HybridEvaluationCase): CloudEvaluationStepResult {
        return CloudEvaluationStepResult.PendingRealProvider(
            "Real Google Gemini ($modelName) not invoked in offline readiness check; requires controlled owner smoke test."
        )
    }
}

/**
 * Explicit test-only adapter for verifying SmartResultFusion and routing contracts in unit tests.
 * Always reports CloudEvalExecutionType.SIMULATED_HARNESS_CONTRACT_CHECK (never real Gemini accuracy).
 */
class SimulatedHarnessContractAdapter : CloudEvaluationAdapter {
    override suspend fun analyze(modelName: String, evalCase: HybridEvaluationCase): CloudEvaluationStepResult {
        val sim = evalCase.simulatedContractOutput
            ?: return CloudEvaluationStepResult.PendingRealProvider("No simulated contract payload for ${evalCase.caseId}")
        return CloudEvaluationStepResult.Completed(output = sim, providerType = "SIMULATED_HARNESS_CONTRACT_CHECK")
    }
}

data class HybridEvaluationCase(
    val caseId: String,
    val description: String,
    val cohort: EvaluationCohort,
    val isRepeatMemoryCase: Boolean,
    val rawOcrText: String,
    val barcodes: List<BarcodeCandidate>,
    val imageLabels: List<ImageLabelCandidate>,
    val quality: ImageQualityAssessment,
    val expectedProductTokens: List<String>,
    val expectedSize: String?,
    val expectedPrice: Long?,
    val expectedSkipCloudWhenMemoryPresent: Boolean,
    val simulatedContractOutput: GeminiStructuredOutputDto? = null
)

data class HybridEvaluationSummary(
    val mode: EvaluationPipelineMode,
    val executionType: CloudEvalExecutionType,
    val modelName: String?,
    val totalCases: Int,
    val knownInMemoryCount: Int,
    val unseenNewProductCount: Int,
    val exactProductMatchedCount: Int,
    val variantOrSizeMatchedCount: Int,
    val usablePriceCount: Int,
    val cloudCallsDispatched: Int,
    val cloudCallsPendingRealProvider: Int,
    val cloudCallsAvoidedOnMemoryHits: Int,
    val averageElapsedMs: Double,
    val disclaimerVi: String
)

/**
 * 4-pipeline evaluation harness executing the real Quick Scan, Product Memory,
 * Hybrid Routing, and Result Fusion engines across the curated product dataset.
 *
 * Strictly distinguishes:
 * - Local deterministic execution (QUICK_SCAN_ONLY, QUICK_SCAN_PLUS_PRODUCT_MEMORY)
 * - PENDING_REAL_PROVIDER (before controlled owner Gemini smoke test)
 * - REAL_GEMINI_API (live approved benchmark only)
 * - SIMULATED_HARNESS_CONTRACT_CHECK (CI fusion contract check ONLY; never reported as Gemini accuracy)
 */
object HybridEvaluationRunner {

    suspend fun evaluateSuite(
        accountKey: String,
        cases: List<HybridEvaluationCase>,
        availableCategories: List<CategoryCandidate>,
        memoryRepository: ProductMemoryRepository,
        quickScanEngine: QuickScanEngine = QuickScanEngine(),
        cloudAdapter: CloudEvaluationAdapter = PendingRealGeminiEvaluationAdapter,
        cloudExecutionType: CloudEvalExecutionType = CloudEvalExecutionType.PENDING_REAL_PROVIDER
    ): List<HybridEvaluationSummary> {
        val hybridEngine = HybridRecognitionEngine(memoryRepository)
        val results = mutableListOf<HybridEvaluationSummary>()
        val knownCount = cases.count { it.cohort == EvaluationCohort.KNOWN_IN_MEMORY }
        val unseenCount = cases.count { it.cohort == EvaluationCohort.UNSEEN_NEW_PRODUCT }

        for (mode in EvaluationPipelineMode.entries) {
            var productMatched = 0
            var sizeMatched = 0
            var priceUsable = 0
            var cloudCalls = 0
            var pendingCalls = 0
            var avoidedCalls = 0
            var totalNs = 0L

            for (c in cases) {
                val t0 = System.nanoTime()
                val quickDraft = quickScanEngine.analyzeSignals(
                    draftUuid = SnapDraftResult.newUuid(),
                    accountKey = accountKey,
                    scanType = SmartSnapScanType.PRODUCT,
                    originalImagePath = "/eval/${c.caseId}.jpg",
                    quality = c.quality,
                    rawOcrText = c.rawOcrText,
                    barcodes = c.barcodes,
                    imageLabels = c.imageLabels,
                    availableCategories = availableCategories,
                    nowDateTime = LocalDateTime.of(2026, 12, 6, 10, 0, 0)
                )

                val finalDraft = when (mode) {
                    EvaluationPipelineMode.QUICK_SCAN_ONLY -> quickDraft
                    EvaluationPipelineMode.QUICK_SCAN_PLUS_PRODUCT_MEMORY -> {
                        val assessment = hybridEngine.assessLocal(quickDraft, c.quality, availableCategories)
                        if (c.isRepeatMemoryCase && !assessment.cloudEligibility.shouldOfferCloud) {
                            avoidedCalls++
                        }
                        assessment.draft
                    }
                    EvaluationPipelineMode.HYBRID_GEMINI_FLASH_LITE,
                    EvaluationPipelineMode.HYBRID_GEMINI_FLASH -> {
                        val assessment = hybridEngine.assessLocal(quickDraft, c.quality, availableCategories)
                        if (assessment.cloudEligibility.shouldOfferCloud) {
                            when (val step = cloudAdapter.analyze(mode.modelName!!, c)) {
                                is CloudEvaluationStepResult.Completed -> {
                                    cloudCalls++
                                    SmartResultFusion.fuseWithGemini(
                                        existingDraft = assessment.draft,
                                        gemini = step.output,
                                        availableCategories = availableCategories,
                                        matchedMemory = assessment.matchedMemory,
                                        providerType = step.providerType
                                    )
                                }
                                is CloudEvaluationStepResult.PendingRealProvider -> {
                                    pendingCalls++
                                    assessment.draft
                                }
                            }
                        } else {
                            if (c.isRepeatMemoryCase && !assessment.cloudEligibility.shouldOfferCloud) {
                                avoidedCalls++
                            }
                            assessment.draft
                        }
                    }
                }
                totalNs += (System.nanoTime() - t0)

                val normTitle = ReceiptScanParser.normalizeAsciiUpper(
                    listOfNotNull(
                        finalDraft.extractedTitle,
                        finalDraft.productName,
                        finalDraft.productBrand,
                        finalDraft.productVariant
                    ).joinToString(" ")
                )
                val allTokensFound = c.expectedProductTokens.all { tok ->
                    normTitle.contains(ReceiptScanParser.normalizeAsciiUpper(tok))
                }
                if (allTokensFound) productMatched++

                if (c.expectedSize == null || finalDraft.packageSize.equals(c.expectedSize, ignoreCase = true)) {
                    sizeMatched++
                }
                if (c.expectedPrice == null || finalDraft.suggestedAmount == c.expectedPrice) {
                    priceUsable++
                }
            }

            val resolvedExecType = when {
                mode == EvaluationPipelineMode.QUICK_SCAN_ONLY ||
                    mode == EvaluationPipelineMode.QUICK_SCAN_PLUS_PRODUCT_MEMORY -> CloudEvalExecutionType.LOCAL_DETERMINISTIC
                pendingCalls > 0 && cloudCalls == 0 -> CloudEvalExecutionType.PENDING_REAL_PROVIDER
                else -> cloudExecutionType
            }
            val disclaimer = when (resolvedExecType) {
                CloudEvalExecutionType.LOCAL_DETERMINISTIC -> "Đo lường thực tế hoàn toàn trên thiết bị (Quick Scan / Product Memory)."
                CloudEvalExecutionType.PENDING_REAL_PROVIDER -> "CHƯA CHẠY GEMINI THẬT ($pendingCalls ca đang chờ smoke test được phê duyệt); không suy đoán độ chính xác AI Cloud."
                CloudEvalExecutionType.SIMULATED_HARNESS_CONTRACT_CHECK -> "CHỈ KIỂM TRA HỢP ĐỒNG FUSION MÔ PHỎNG; KHÔNG PHẢI ĐỘ CHÍNH XÁC GEMINI THẬT."
                CloudEvalExecutionType.REAL_GEMINI_API -> "Đo lường thực tế qua Google Gemini API."
            }

            val avgMs = if (cases.isEmpty()) 0.0 else (totalNs / 1_000_000.0) / cases.size
            results.add(
                HybridEvaluationSummary(
                    mode = mode,
                    executionType = resolvedExecType,
                    modelName = mode.modelName,
                    totalCases = cases.size,
                    knownInMemoryCount = knownCount,
                    unseenNewProductCount = unseenCount,
                    exactProductMatchedCount = productMatched,
                    variantOrSizeMatchedCount = sizeMatched,
                    usablePriceCount = priceUsable,
                    cloudCallsDispatched = cloudCalls,
                    cloudCallsPendingRealProvider = pendingCalls,
                    cloudCallsAvoidedOnMemoryHits = avoidedCalls,
                    averageElapsedMs = avgMs,
                    disclaimerVi = disclaimer
                )
            )
        }
        return results
    }
}
