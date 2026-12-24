package com.moneylens.app.data.smartsnap

import com.moneylens.app.data.money

data class HybridAssessment(
    val draft: SnapDraftResult,
    val hybridState: HybridRecognitionState,
    val memoryOutcome: ProductMemoryMatchOutcome,
    val matchedMemory: ProductMemoryEntry?,
    val candidateMemories: List<ProductMemoryEntry>,
    val unitComparison: UnitComparisonResult,
    val fieldProvenance: Map<SmartSnapEditableField, FieldProvenance>,
    val cloudEligibility: CloudEligibilityDecision,
    val buddyMessageVi: String,
    val priceComparisonSummaryVi: String?
)

/**
 * Core SS-03 V2 Hybrid AI Routing Engine (Local First -> Product Memory -> Conditional Gemini Free Tier).
 *
 * Routing guarantees:
 * 1. Always runs local Quick Scan first and checks account-scoped Product Memory.
 * 2. Skips Gemini completely when local OCR/Barcode/Product Memory already identifies the item cleanly.
 * 3. Blocks Gemini when image quality is insufficient (asks user to retake) or sensitive PII/VietQR is detected.
 * 4. Recommends Gemini ONLY for ambiguous, partial, or unrecognized products when quality & privacy pass.
 */
class HybridRecognitionEngine(
    private val productMemoryRepository: ProductMemoryRepository? = null,
    private val visualMemoryRepository: ProductVisualMemoryRepository? = null,
    private val imageEmbedder: ProductImageEmbedderPort? = null
) {

    suspend fun assessLocal(
        quickDraft: SnapDraftResult,
        quality: ImageQualityAssessment,
        availableCategories: List<CategoryCandidate>,
        historyLookup: PersonalPurchaseHistoryLookup? = null,
        referencePriceProvider: ReferencePriceProvider = NoOpReferencePriceProvider,
        allowProductMemory: Boolean = true
    ): HybridAssessment {
        // Receipts stay strictly in Receipt Quick Scan flow (never upload full receipts to product Gemini flow)
        if (quickDraft.scanType == SmartSnapScanType.RECEIPT) {
            val state = when {
                !quality.isAcceptable && quickDraft.suggestedAmount == null && quickDraft.merchantName == null ->
                    HybridRecognitionState.IMAGE_QUALITY_INSUFFICIENT
                quickDraft.receiptAnalysis?.recognition == ReceiptRecognition.MATCHED && quality.isAcceptable ->
                    HybridRecognitionState.IDENTIFIED
                quickDraft.suggestedAmount != null || quickDraft.merchantName != null ->
                    HybridRecognitionState.PARTIALLY_IDENTIFIED
                else -> HybridRecognitionState.UNKNOWN
            }
            val msg = when (state) {
                HybridRecognitionState.IMAGE_QUALITY_INSUFFICIENT ->
                    "Ảnh hóa đơn hơi mờ hoặc thiếu sáng nên mình chưa đọc rõ được. Bạn chụp lại rõ nét hơn nhé!"
                HybridRecognitionState.IDENTIFIED ->
                    "Mình đã đọc tổng hóa đơn và cửa hàng từ ảnh. Bạn kiểm tra nhanh trước khi lưu nhé!"
                else ->
                    "Mình mới đọc được một phần hóa đơn. Bạn kiểm tra và bổ sung giúp mình nhé!"
            }
            val updatedDraft = quickDraft.copy(hybridState = state)
            return HybridAssessment(
                draft = updatedDraft,
                hybridState = state,
                memoryOutcome = ProductMemoryMatchOutcome.NoMatch,
                matchedMemory = null,
                candidateMemories = emptyList(),
                unitComparison = UnitComparisonResult.UNKNOWN,
                fieldProvenance = updatedDraft.fieldProvenance,
                cloudEligibility = CloudEligibilityDecision.SKIP_LOCAL_SUFFICIENT,
                buddyMessageVi = msg,
                priceComparisonSummaryVi = null
            )
        }

        // Product / Barcode Hybrid Pipeline
        val barcodes = quickDraft.barcodeValue?.let {
            listOf(BarcodeCandidate(it, quickDraft.barcodeFormat ?: "BARCODE"))
        }.orEmpty()
        val labels = quickDraft.genericLabels.map { ImageLabelCandidate(it, 0.8f) }
        val extraction = ProductScanParser.parse(barcodes, quickDraft.rawOcrPreview, labels).withoutUnlinkedPrice()
            .let { if (quickDraft.productFocus != null) it.requireObservedPriceLabel(quickDraft.rawOcrPreview) else it }

        val memoryOutcome = if (allowProductMemory) productMemoryRepository?.matchProduct(
            accountKey = quickDraft.accountKey,
            barcodeValue = extraction.barcodeValue,
            productName = extraction.productName ?: quickDraft.productName,
            brand = extraction.brand ?: quickDraft.productBrand,
            variant = extraction.variant ?: quickDraft.productVariant,
            packageSize = extraction.packageSize ?: quickDraft.packageSize,
            unitFamily = extraction.unitFamily,
            normalizedUnitQuantityBase = extraction.normalizedUnitQuantityBase,
            requireExactIdentity = quickDraft.productFocus != null
        ) ?: ProductMemoryMatchOutcome.NoMatch else ProductMemoryMatchOutcome.NoMatch

        val matchedMemory = (memoryOutcome as? ProductMemoryMatchOutcome.ExactMatch)?.entry
        val candidateMemories = (memoryOutcome as? ProductMemoryMatchOutcome.AmbiguousCandidates)?.candidates.orEmpty()

        val (priceSuggestion, unitComparison) = PriceIntelligenceEngine.resolveForHybridProduct(
            accountKey = quickDraft.accountKey,
            extraction = extraction,
            matchedMemory = matchedMemory,
            historyLookup = null,
            geminiPriceEvidence = null,
            referencePriceProvider = referencePriceProvider
        )

        val resolvedName = matchedMemory?.productName
            ?: extraction.productName
            ?: quickDraft.productName
        val resolvedBrand = matchedMemory?.brand ?: extraction.brand ?: quickDraft.productBrand
        val resolvedVariant = matchedMemory?.variant ?: extraction.variant ?: quickDraft.productVariant
        val resolvedSize = matchedMemory?.packageSize ?: extraction.packageSize ?: quickDraft.packageSize
        val resolvedUnit = matchedMemory?.packageUnit ?: extraction.packageUnit ?: quickDraft.packageUnit

        val categorySuggestion = if (matchedMemory?.categoryName != null) {
            CategorySuggestion(
                categoryId = matchedMemory.categoryId,
                categoryName = matchedMemory.categoryName,
                isLowConfidence = false,
                evidenceNote = "Danh mục lấy từ Bộ nhớ sản phẩm."
            )
        } else {
            com.moneylens.app.data.CategoryAutoMatcher.suggest(
                availableCategories = availableCategories,
                productName = resolvedName,
                accountKey = quickDraft.accountKey
            )
        }

        val hasQualityBlocker = !quality.isAcceptable && resolvedName == null && extraction.barcodeValue == null
        val privacyCheck = CloudPrivacyTextSanitizer.evaluateForCloud(
            rawOcrText = quickDraft.rawOcrPreview,
            rawBarcode = extraction.barcodeValue
        )

        val hybridState = when {
            hasQualityBlocker || (!quality.isAcceptable && matchedMemory == null && extraction.visibleUnitPrice == null) ->
                HybridRecognitionState.IMAGE_QUALITY_INSUFFICIENT
            quickDraft.productFocus?.state in setOf(ProductFocusState.MULTIPLE_OBJECTS, ProductFocusState.MULTIPLE_BARCODES) ->
                HybridRecognitionState.AMBIGUOUS
            quickDraft.productFocus?.state in setOf(ProductFocusState.RECEIPT_TEXT, ProductFocusState.NO_OBJECT) ->
                HybridRecognitionState.UNKNOWN
            candidateMemories.isNotEmpty() ->
                HybridRecognitionState.AMBIGUOUS
            matchedMemory != null ->
                HybridRecognitionState.IDENTIFIED
            resolvedName != null && extraction.barcodeValue != null &&
                (resolvedBrand != null || extraction.unresolvedTitleCandidates.isEmpty()) ->
                HybridRecognitionState.IDENTIFIED
            resolvedName != null || extraction.barcodeValue != null || quickDraft.genericLabels.isNotEmpty() ->
                HybridRecognitionState.PARTIALLY_IDENTIFIED
            else ->
                HybridRecognitionState.UNKNOWN
        }

        val cloudEligibility = when {
            !privacyCheck.isAllowed -> CloudEligibilityDecision.BLOCKED_PRIVACY_SENSITIVE
            hybridState == HybridRecognitionState.IMAGE_QUALITY_INSUFFICIENT -> CloudEligibilityDecision.BLOCKED_QUALITY_INSUFFICIENT
            hybridState == HybridRecognitionState.IDENTIFIED -> CloudEligibilityDecision.SKIP_LOCAL_SUFFICIENT
            quickDraft.productFocus?.state == ProductFocusState.RECEIPT_TEXT ->
                CloudEligibilityDecision.BLOCKED_PRIVACY_SENSITIVE
            quickDraft.productFocus != null && (!quality.isAcceptable || quality.isBlurry) ->
                CloudEligibilityDecision.BLOCKED_QUALITY_INSUFFICIENT
            quickDraft.productFocus != null && !quickDraft.hasSelectedCloudProduct() -> CloudEligibilityDecision.BLOCKED_UNSELECTED_PRODUCT
            hybridState == HybridRecognitionState.AMBIGUOUS -> CloudEligibilityDecision.RECOMMENDED_AMBIGUOUS
            else -> CloudEligibilityDecision.RECOMMENDED_INCOMPLETE
        }

        val provenance = buildMap {
            putAll(quickDraft.fieldProvenance)
            if (matchedMemory != null) {
                put(
                    SmartSnapEditableField.TITLE,
                    if (extraction.barcodeValue != null && matchedMemory.barcodeValue == extraction.barcodeValue) {
                        FieldProvenance.BARCODE
                    } else {
                        FieldProvenance.PRODUCT_MEMORY
                    }
                )
                if (matchedMemory.brand != null) put(SmartSnapEditableField.MERCHANT, FieldProvenance.PRODUCT_MEMORY)
                if (matchedMemory.categoryName != null) put(SmartSnapEditableField.CATEGORY, FieldProvenance.PRODUCT_MEMORY)
            } else if (resolvedName != null) {
                put(SmartSnapEditableField.TITLE, FieldProvenance.LOCAL_OCR)
            }
            if (priceSuggestion.amount != null) {
                put(
                    SmartSnapEditableField.AMOUNT,
                    when (priceSuggestion.source) {
                        AmountSource.VISIBLE_PRICE -> FieldProvenance.LOCAL_OCR
                        AmountSource.PERSONAL_HISTORY -> FieldProvenance.PRODUCT_MEMORY
                        AmountSource.USER_ENTERED -> FieldProvenance.USER_ENTERED
                        else -> FieldProvenance.SYSTEM_DEFAULT
                    }
                )
            }
            for (edited in quickDraft.userEditedFields) {
                put(edited, FieldProvenance.USER_ENTERED)
            }
        }

        val priceComparisonSummary = buildPriceComparisonSummary(matchedMemory, unitComparison, priceSuggestion)
        val buddyMessage = buildBuddyMessage(
            state = hybridState,
            resolvedName = resolvedName,
            resolvedSize = resolvedSize,
            matchedMemory = matchedMemory,
            candidateMemories = candidateMemories,
            memoryOutcome = memoryOutcome,
            priceSuggestion = priceSuggestion,
            unitComparison = unitComparison,
            qualityReason = quality.reasonVi
        )

        val buddyState = when (hybridState) {
            HybridRecognitionState.IMAGE_QUALITY_INSUFFICIENT -> BuddyState.IMAGE_NOT_CLEAR
            HybridRecognitionState.CLOUD_UNAVAILABLE -> BuddyState.CLOUD_AI_UNAVAILABLE
            HybridRecognitionState.UNKNOWN -> BuddyState.PRODUCT_NOT_IDENTIFIED
            HybridRecognitionState.AMBIGUOUS -> BuddyState.NEEDS_USER_REVIEW
            HybridRecognitionState.PARTIALLY_IDENTIFIED ->
                if (priceSuggestion.amount == null) BuddyState.PRICE_NOT_IDENTIFIED else BuddyState.NEEDS_USER_REVIEW
            HybridRecognitionState.IDENTIFIED ->
                if (priceSuggestion.amount == null) BuddyState.PRICE_NOT_IDENTIFIED
                else if (priceSuggestion.source == AmountSource.PERSONAL_HISTORY) BuddyState.NEEDS_USER_REVIEW
                else BuddyState.RECOGNIZED_SUCCESS
        }

        val analysisStatus = when (hybridState) {
            HybridRecognitionState.IMAGE_QUALITY_INSUFFICIENT -> AnalysisStatus.UNCLEAR_IMAGE
            HybridRecognitionState.UNKNOWN, HybridRecognitionState.CLOUD_UNAVAILABLE -> AnalysisStatus.NOT_IDENTIFIED
            HybridRecognitionState.AMBIGUOUS, HybridRecognitionState.PARTIALLY_IDENTIFIED -> AnalysisStatus.PARTIAL
            HybridRecognitionState.IDENTIFIED ->
                if (priceSuggestion.amount != null && priceSuggestion.conflictingCandidates.isEmpty()) AnalysisStatus.SUCCESS
                else AnalysisStatus.PARTIAL
        }

        val combinedNotes = buildList {
            addAll(quickDraft.evidenceNotes)
            if (memoryOutcome is ProductMemoryMatchOutcome.ExactMatch) add(memoryOutcome.matchReason)
            if (memoryOutcome is ProductMemoryMatchOutcome.AmbiguousCandidates) add(memoryOutcome.reasonVi)
            priceSuggestion.evidenceNote?.let { add(it) }
        }.distinct()

        val titleCandidate = resolvedName
            ?: extraction.barcodeValue?.let { "Sản phẩm mã $it" }

        val updatedDraft = quickDraft.copy(
            analysisSource = if (matchedMemory != null) AnalysisSource.HYBRID_LOCAL_MEMORY else quickDraft.analysisSource,
            analysisStatus = analysisStatus,
            buddyState = buddyState,
            productName = resolvedName,
            merchantName = quickDraft.merchantName ?: matchedMemory?.lastMerchant ?: resolvedBrand,
            extractedTitle = if (SmartSnapEditableField.TITLE in quickDraft.userEditedFields) quickDraft.extractedTitle else titleCandidate,
            suggestedAmount = if (SmartSnapEditableField.AMOUNT in quickDraft.userEditedFields) quickDraft.suggestedAmount else priceSuggestion.amount,
            amountSource = if (SmartSnapEditableField.AMOUNT in quickDraft.userEditedFields) AmountSource.USER_ENTERED else priceSuggestion.source,
            amountEvidenceNote = priceSuggestion.evidenceNote,
            historyHintAmount = matchedMemory?.lastConfirmedPrice ?: quickDraft.historyHintAmount,
            historyHintDate = matchedMemory?.lastPurchasedDateLabel ?: quickDraft.historyHintDate,
            historyHintTitle = matchedMemory?.productName ?: quickDraft.historyHintTitle,
            conflictingAmounts = priceSuggestion.conflictingCandidates,
            categoryId = if (SmartSnapEditableField.CATEGORY in quickDraft.userEditedFields) quickDraft.categoryId else categorySuggestion.categoryId,
            categoryName = if (SmartSnapEditableField.CATEGORY in quickDraft.userEditedFields) quickDraft.categoryName else categorySuggestion.categoryName,
            categoryLowConfidence = categorySuggestion.isLowConfidence,
            evidenceNotes = combinedNotes,
            productBrand = resolvedBrand,
            productVariant = resolvedVariant,
            packageSize = resolvedSize,
            packageUnit = resolvedUnit,
            hybridState = hybridState,
            fieldProvenance = provenance,
            matchedMemoryId = matchedMemory?.memoryId,
            updatedAtMillis = System.currentTimeMillis()
        )

        return HybridAssessment(
            draft = updatedDraft,
            hybridState = hybridState,
            memoryOutcome = memoryOutcome,
            matchedMemory = matchedMemory,
            candidateMemories = candidateMemories,
            unitComparison = unitComparison,
            fieldProvenance = provenance,
            cloudEligibility = cloudEligibility,
            buddyMessageVi = buddyMessage,
            priceComparisonSummaryVi = priceComparisonSummary
        )
    }

    private fun buildPriceComparisonSummary(
        matchedMemory: ProductMemoryEntry?,
        unitComparison: UnitComparisonResult,
        priceSuggestion: PriceIntelligenceSuggestion
    ): String? {
        if (matchedMemory == null) return null
        val merchantPart = matchedMemory.lastMerchant?.let { " tại $it" }.orEmpty()
        val datePart = matchedMemory.lastPurchasedDateLabel?.let { " ngày $it" }.orEmpty()
        val sizePart = matchedMemory.packageSize?.let { " ($it)" }.orEmpty()
        return when (unitComparison) {
            UnitComparisonResult.INCOMPATIBLE_OR_DIFFERENT_SIZE ->
                "Lịch sử có ${matchedMemory.productName}$sizePart: ${money(matchedMemory.lastConfirmedPrice)}$merchantPart$datePart · Khác dung tích/quy cách nên không tự áp giá."
            else -> {
                val avgPart = if (matchedMemory.priceObservationCount > 1) {
                    " · TB ${money(matchedMemory.averageConfirmedPrice)} (${matchedMemory.priceObservationCount} lần)"
                } else ""
                val visiblePart = if (priceSuggestion.source == AmountSource.VISIBLE_PRICE && priceSuggestion.amount != null) {
                    " · Giá trên ảnh: ${money(priceSuggestion.amount)}"
                } else ""
                "Giá gần nhất: ${money(matchedMemory.lastConfirmedPrice)}$merchantPart$datePart$avgPart$visiblePart"
            }
        }
    }

    private fun buildBuddyMessage(
        state: HybridRecognitionState,
        resolvedName: String?,
        resolvedSize: String?,
        matchedMemory: ProductMemoryEntry?,
        candidateMemories: List<ProductMemoryEntry>,
        memoryOutcome: ProductMemoryMatchOutcome,
        priceSuggestion: PriceIntelligenceSuggestion,
        unitComparison: UnitComparisonResult,
        qualityReason: String?
    ): String {
        return when (state) {
            HybridRecognitionState.IMAGE_QUALITY_INSUFFICIENT ->
                qualityReason ?: "Ảnh này hơi mờ hoặc thiếu ánh sáng nên mình chưa đọc chắc được. Bạn chụp lại rõ nét hơn nhé!"
            HybridRecognitionState.IDENTIFIED -> {
                if (matchedMemory != null) {
                    val sizeText = matchedMemory.packageSize?.let { " ($it)" }.orEmpty()
                    val merchantText = matchedMemory.lastMerchant?.let { " tại $it" }.orEmpty()
                    val dateText = matchedMemory.lastPurchasedDateLabel?.let { " ngày $it" }.orEmpty()
                    if (unitComparison == UnitComparisonResult.INCOMPATIBLE_OR_DIFFERENT_SIZE) {
                        "Mình nhận ra sản phẩm quen nhưng dung tích/quy cách có thể khác (${matchedMemory.packageSize ?: "trước đây"}). Bạn kiểm tra lại giá nhé!"
                    } else {
                        "Mình nhận ra ${matchedMemory.productName}$sizeText. Giá gần nhất ${money(matchedMemory.lastConfirmedPrice)}$merchantText$dateText."
                    }
                } else {
                    val sizeText = resolvedSize?.let { " ($it)" }.orEmpty()
                    val priceText = priceSuggestion.amount?.let { " · Giá nhìn thấy ${money(it)}" }.orEmpty()
                    "Mình nhận ra ${resolvedName ?: "sản phẩm"}$sizeText$priceText. Bạn kiểm tra nhanh trước khi lưu nhé!"
                }
            }
            HybridRecognitionState.AMBIGUOUS -> {
                val names = candidateMemories.take(2).joinToString(" / ") {
                    listOfNotNull(it.productName, it.packageSize).joinToString(" ")
                }
                val reason = (memoryOutcome as? ProductMemoryMatchOutcome.AmbiguousCandidates)?.reasonVi
                reason ?: "Mình thấy có vài biến thể hoặc dung tích khác nhau ($names). Bạn chọn đúng loại hoặc hỏi AI Online kiểm tra kỹ hơn nhé!"
            }
            HybridRecognitionState.PARTIALLY_IDENTIFIED -> {
                if (resolvedName != null && priceSuggestion.amount == null) {
                    "Mình đọc được \"$resolvedName\" nhưng chưa thấy giá rõ. Bạn nhập giá hoặc hỏi AI Online kiểm tra kỹ hơn nhé!"
                } else {
                    "Mình mới nhận diện được một phần thông tin. Bạn bổ sung hoặc hỏi AI Online để nhận diện chính xác hơn nhé!"
                }
            }
            HybridRecognitionState.CLOUD_UNAVAILABLE ->
                "AI Cloud tạm thời không khả dụng. Ảnh vẫn được giữ nguyên để bạn nhập thủ công nhé!"
            HybridRecognitionState.UNKNOWN ->
                "Mình chưa chắc chắn sản phẩm này là gì. Bạn có thể hỏi AI Online kiểm tra kỹ hơn hoặc nhập thông tin thủ công nhé!"
        }
    }
}


internal fun SnapDraftResult.hasSelectedCloudProduct(): Boolean =
    scanType == SmartSnapScanType.PRODUCT && resolvedSourceType == SmartSnapSourceType.PRODUCT_SCAN &&
        productFocus?.let { it.userSelected && it.state == ProductFocusState.USER_SELECTED && it.roi != null } == true
