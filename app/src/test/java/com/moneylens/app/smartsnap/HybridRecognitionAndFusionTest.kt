package com.moneylens.app.smartsnap

import com.moneylens.app.data.smartsnap.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime

class HybridRecognitionAndFusionTest {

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
        sharpnessScore = 160.0,
        averageLuma = 140.0,
        width = 1200,
        height = 1600,
        reasonVi = null
    )

    private val blurryQuality = ImageQualityAssessment(
        isAcceptable = false,
        isBlurry = true,
        isTooDark = false,
        isTooBright = false,
        sharpnessScore = 9.0,
        averageLuma = 110.0,
        width = 1200,
        height = 1600,
        reasonVi = "Ảnh bị mờ, chưa đủ nét."
    )

    @Before
    fun setup() {
        ProductMemoryCache.clearAll()
        tempRoot = Files.createTempDirectory("hybrid_fusion_test_").toFile()
        val smartSnapRoot = SmartSnapPrivacyStorage.rootDir(File(tempRoot, "files").apply { mkdirs() })
        memoryRepo = ProductMemoryRepository(smartSnapRoot)
    }

    @After
    fun teardown() {
        ProductMemoryCache.clearAll()
        tempRoot.deleteRecursively()
    }

    @Test
    fun `DEMO 01 and 02 - blurry image blocks cloud while clear repeat memory scan skips Gemini`() = runBlocking {
        val quickEngine = QuickScanEngine()
        val hybridEngine = HybridRecognitionEngine(memoryRepo)

        // Blurry unknown image -> IMAGE_QUALITY_INSUFFICIENT and BLOCKED_QUALITY_INSUFFICIENT
        val blurryDraft = quickEngine.analyzeSignals(
            draftUuid = SnapDraftResult.newUuid(),
            accountKey = "user_42",
            scanType = SmartSnapScanType.PRODUCT,
            originalImagePath = "/tmp/blur.jpg",
            quality = blurryQuality,
            rawOcrText = "",
            barcodes = emptyList(),
            imageLabels = emptyList(),
            availableCategories = categories
        )
        val blurryAssessment = hybridEngine.assessLocal(blurryDraft, blurryQuality, categories)
        assertEquals(HybridRecognitionState.IMAGE_QUALITY_INSUFFICIENT, blurryAssessment.hybridState)
        assertEquals(CloudEligibilityDecision.BLOCKED_QUALITY_INSUFFICIENT, blurryAssessment.cloudEligibility)
        assertFalse(blurryAssessment.cloudEligibility.shouldOfferCloud)

        // Learn confirmed item first (after user confirmed)
        memoryRepo.learnConfirmedPurchase(
            transactionId = 1,
            accountKey = "user_42",
            productName = "Trà xanh C2 Hương chanh 360ml",
            confirmedPrice = 10_000L,
            barcodeValue = "8935049501234",
            brand = "C2",
            variant = "Chanh",
            packageSize = "360ml",
            merchantName = "Circle K",
            purchasedDateLabel = "04/12/2026"
        )

        // Repeat scan -> IDENTIFIED via Product Memory & skips Gemini (zero cloud call!)
        val repeatDraft = quickEngine.analyzeSignals(
            draftUuid = SnapDraftResult.newUuid(),
            accountKey = "user_42",
            scanType = SmartSnapScanType.PRODUCT,
            originalImagePath = "/tmp/c2.jpg",
            quality = clearQuality,
            rawOcrText = "C2 360ml",
            barcodes = listOf(BarcodeCandidate("8935049501234", "EAN-13")),
            imageLabels = emptyList(),
            availableCategories = categories
        )
        val repeatAssessment = hybridEngine.assessLocal(repeatDraft, clearQuality, categories)
        assertEquals(HybridRecognitionState.IDENTIFIED, repeatAssessment.hybridState)
        assertEquals(CloudEligibilityDecision.SKIP_LOCAL_SUFFICIENT, repeatAssessment.cloudEligibility)
        assertEquals(10_000L, repeatAssessment.draft.suggestedAmount)
        assertEquals(AmountSource.PERSONAL_HISTORY, repeatAssessment.draft.amountSource)
        assertEquals(FieldProvenance.BARCODE, repeatAssessment.fieldProvenance[SmartSnapEditableField.TITLE])
        assertTrue(repeatAssessment.buddyMessageVi.contains("10.000đ"))
        assertTrue(repeatAssessment.buddyMessageVi.contains("Circle K"))
    }

    @Test
    fun `DEMO 03 and 04 - unit-aware price memory prevents 180ml price from blindly applying to 1L`() = runBlocking {
        val quickEngine = QuickScanEngine()
        val hybridEngine = HybridRecognitionEngine(memoryRepo)

        memoryRepo.learnConfirmedPurchase(
            transactionId = 1,
            accountKey = "user_42",
            productName = "Sữa tươi TH True Milk Ít đường 180ml",
            confirmedPrice = 8_500L,
            barcodeValue = "8935217400180",
            brand = "TH True Milk",
            variant = "Ít đường",
            packageSize = "180ml",
            merchantName = "WinMart",
            purchasedDateLabel = "03/12/2026"
        )

        val scan1L = quickEngine.analyzeSignals(
            draftUuid = SnapDraftResult.newUuid(),
            accountKey = "user_42",
            scanType = SmartSnapScanType.PRODUCT,
            originalImagePath = "/tmp/th1l.jpg",
            quality = clearQuality,
            rawOcrText = "TH True Milk Ít đường 1L",
            barcodes = listOf(BarcodeCandidate("8935217400180", "EAN-13")),
            imageLabels = emptyList(),
            availableCategories = categories
        )
        val assessment = hybridEngine.assessLocal(scan1L, clearQuality, categories)
        assertEquals(HybridRecognitionState.AMBIGUOUS, assessment.hybridState)
        assertEquals(CloudEligibilityDecision.RECOMMENDED_AMBIGUOUS, assessment.cloudEligibility)
        assertNull(assessment.draft.suggestedAmount)
        assertEquals(AmountSource.UNKNOWN, assessment.draft.amountSource)
        assertEquals(1, assessment.candidateMemories.size)

        // Also test PriceIntelligenceEngine directly for unit comparison conflict
        val extraction1L = ProductScanParser.parse(emptyList(), "TH True Milk Ít đường 1L", emptyList())
        val (price1L, cmp) = PriceIntelligenceEngine.resolveForHybridProduct(
            accountKey = "user_42",
            extraction = extraction1L,
            matchedMemory = assessment.candidateMemories.first(),
            historyLookup = null
        )
        assertEquals(UnitComparisonResult.INCOMPATIBLE_OR_DIFFERENT_SIZE, cmp)
        assertNull(price1L.amount)
    }

    @Test
    fun `DEMO 05 - Gemini fusion upgrades partial draft while strictly protecting userEditedFields and locked states`() = runBlocking {
        val quickEngine = QuickScanEngine()
        val hybridEngine = HybridRecognitionEngine(memoryRepo)

        val partialDraft = quickEngine.analyzeSignals(
            draftUuid = SnapDraftResult.newUuid(),
            accountKey = "user_42",
            scanType = SmartSnapScanType.PRODUCT,
            originalImagePath = "/tmp/snack.jpg",
            quality = clearQuality,
            rawOcrText = "80g",
            barcodes = emptyList(),
            imageLabels = listOf(ImageLabelCandidate("Snack", 0.85f)),
            availableCategories = categories,
            nowDateTime = LocalDateTime.of(2026, 12, 6, 11, 0, 0)
        )
        val partialAssessment = hybridEngine.assessLocal(partialDraft, clearQuality, categories)
        assertEquals(HybridRecognitionState.PARTIALLY_IDENTIFIED, partialAssessment.hybridState)
        assertEquals(CloudEligibilityDecision.RECOMMENDED_INCOMPLETE, partialAssessment.cloudEligibility)

        // Simulate user having manually edited AMOUNT before calling Gemini
        val userModifiedDraft = partialAssessment.draft.copy(
            suggestedAmount = 19_500L,
            amountSource = AmountSource.USER_ENTERED,
            userEditedFields = setOf(SmartSnapEditableField.AMOUNT)
        )

        val geminiOutput = GeminiStructuredOutputDto(
            productName = "Snack Khoai tây Lay's Vị Tảo Biển 80g",
            brand = "Lay's",
            variant = "Vị Tảo Biển",
            packageSize = "80g",
            packageUnit = "g",
            observedText = listOf("Lay's", "Tảo Biển", "80g"),
            productCategoryHint = "Đồ ăn vặt",
            visiblePriceEvidence = GeminiVisiblePriceEvidenceDto(
                amountVnd = 22_000L,
                currency = "VND",
                rawPriceText = "22.000đ",
                isUnitPriceOnly = true
            ),
            evidence = listOf("Đọc nhãn bao bì Lay's Vị Tảo Biển 80g"),
            uncertainty = emptyList(),
            warnings = emptyList()
        )

        val fused = SmartResultFusion.fuseWithGemini(
            existingDraft = userModifiedDraft,
            gemini = geminiOutput,
            availableCategories = categories,
            providerType = "FAKE_QA"
        )

        // Unedited fields upgraded cleanly by Gemini
        assertEquals("Snack Khoai tây Lay's Vị Tảo Biển 80g", fused.extractedTitle)
        assertEquals("Lay's", fused.productBrand)
        assertEquals("Vị Tảo Biển", fused.productVariant)
        assertEquals("80g", fused.packageSize)
        assertEquals(AnalysisSource.HYBRID_GEMINI_ASSIST, fused.analysisSource)
        assertEquals(FieldProvenance.GEMINI_ASSIST, fused.fieldProvenance[SmartSnapEditableField.TITLE])

        // User-edited AMOUNT strictly preserved (NOT overwritten by 22_000L!)
        assertEquals(19_500L, fused.suggestedAmount)
        assertEquals(AmountSource.USER_ENTERED, fused.amountSource)
        assertEquals(FieldProvenance.USER_ENTERED, fused.fieldProvenance[SmartSnapEditableField.AMOUNT])

        // Product Memory remains untouched until confirmed
        assertTrue(memoryRepo.listEntries("user_42").isEmpty())

        // Locked confirmation state (OUTCOME_UNKNOWN) refuses fusion mutation completely
        val lockedDraft = userModifiedDraft.copy(confirmationState = DraftConfirmationState.OUTCOME_UNKNOWN)
        val afterLocked = SmartResultFusion.fuseWithGemini(lockedDraft, geminiOutput, categories)
        assertEquals(lockedDraft, afterLocked)
    }

    @Test
    fun replaysMockStructuredEvidenceThroughProductionFusion() = runBlocking {
        val gson = com.google.gson.GsonBuilder().serializeNulls().create()
        val artifact = listOf(File("../qa/ss06-gate3d"), File("qa/ss06-gate3d"))
            .map { File(it, "gate3d2-loopback-replay-input.json") }
            .firstOrNull { it.isFile }
        val fixture = artifact?.let {
            com.google.gson.JsonParser.parseString(it.readText()).asJsonObject.also { json ->
                assertEquals("LOOPBACK_MOCK", json.get("mode").asString)
                assertTrue(json.getAsJsonObject("validator").get("validatorAccepted").asBoolean)
            }.getAsJsonObject("validator")
        }
        val raw = fixture?.get("rawStructuredOutput")?.asString
            ?: """{"productName":"QA","observedText":["QA"],"evidence":["QA"],"uncertainty":[],"warnings":[]}"""
        val validated = gson.fromJson(
            fixture?.get("structuredResponse")?.toString() ?: raw,
            GeminiStructuredOutputDto::class.java
        )
        assertEquals("QA", validated.productName)
        if (artifact != null) {
            assertEquals("QA", gson.fromJson(raw, GeminiStructuredOutputDto::class.java).productName)
        }
        val roi = NormalizedProductRoi(0f, 0f, 1f, 1f)
        val local = QuickScanEngine().analyzeSignals(
            draftUuid = SnapDraftResult.newUuid(),
            accountKey = "user_42",
            scanType = SmartSnapScanType.PRODUCT,
            originalImagePath = "/tmp/qa-product.jpg",
            quality = clearQuality,
            rawOcrText = "QA 250 ml",
            barcodes = emptyList(),
            imageLabels = emptyList(),
            availableCategories = categories,
            nowDateTime = LocalDateTime.of(2026, 12, 6, 11, 0)
        ).copy(productName = "QA", barcodeValue = "8938505974198", packageSize = "250", packageUnit = "ml",
            extractedTitle = "User QA title", suggestedAmount = null,
            amountSource = AmountSource.UNKNOWN,
            userEditedFields = setOf(SmartSnapEditableField.TITLE),
            productFocus = ProductRoiEvidence(roi, ProductFocusState.USER_SELECTED, null, 1, userSelected = true))
        val accounts = listOf("user_42", "user_43")
        for ((index, account) in accounts.withIndex()) {
            assertNotNull(memoryRepo.learnConfirmedPurchase(
                accountKey = account,
                productName = "Existing QA purchase",
                confirmedPrice = 10_000L + index,
                packageSize = "100 g",
                transactionId = (index + 1).toLong()
            ))
        }
        val before = accounts.associateWith { memoryRepo.listEntries(it) }
        assertTrue(before.values.all { it.single().activeObservations.size == 1 })
        val equivalent = validated.copy(packageSize = "25", packageUnit = "cl")
        val conflict = validated.copy(productName = "Different QA")
        val agreement = SmartResultFusion.fuseWithGemini(local, equivalent, categories, providerType = "FAKE_QA")
        val disagreement = SmartResultFusion.fuseWithGemini(local, conflict, categories, providerType = "FAKE_QA")
        assertEquals("User QA title", agreement.extractedTitle)
        assertEquals(local.barcodeValue, agreement.barcodeValue)
        assertNull(agreement.suggestedAmount)
        val quantity = ProductScanParser.parsePackageSize(listOfNotNull(agreement.packageSize, agreement.packageUnit).joinToString(" "))
        assertEquals(250.0, requireNotNull(quantity).normalizedBaseQuantity, 0.001)
        assertEquals(HybridRecognitionState.AMBIGUOUS, disagreement.hybridState)
        assertEquals(local.productName, disagreement.productName)
        assertNull(disagreement.suggestedAmount)
        ProductMemoryCache.clearAll()
        val after = accounts.associateWith { memoryRepo.listEntries(it) }
        assertEquals(before, after)
        println("GATE4A1_FUSION_SNAPSHOT " + gson.toJson(accounts.associateWith {
            mapOf("beforeEntries" to before.getValue(it).size, "afterEntries" to after.getValue(it).size,
                "beforeObservations" to before.getValue(it).sumOf { entry -> entry.activeObservations.size },
                "afterObservations" to after.getValue(it).sumOf { entry -> entry.activeObservations.size })
        }))
        println("GATE3D2_FUSION " + gson.toJson(mapOf(
            "mode" to "MOCK",
            "inputSource" to (artifact?.name ?: "INLINE_REGRESSION_FIXTURE"),
            "rawProviderOutput" to raw,
            "quickScan" to mapOf("name" to local.productName, "size" to local.packageSize, "unit" to local.packageUnit),
            "memoryCandidates" to emptyList<String>(), "validatedOutput" to validated,
            "agreement" to mapOf("title" to agreement.extractedTitle, "barcode" to agreement.barcodeValue,
                "quantityMl" to quantity.normalizedBaseQuantity, "price" to agreement.suggestedAmount),
            "conflict" to mapOf("name" to disagreement.productName, "state" to disagreement.hybridState?.name)
        )))
    }
}
