package com.moneylens.app.data.smartsnap

import com.moneylens.app.data.money

/**
 * Pure, deterministic Result Fusion Engine combining Quick Scan, Product Memory,
 * Gemini structured output, and strict User Override + Confirmation Lock protection.
 */
object SmartResultFusion {

    /**
     * Applies an explicit user choice among AMBIGUOUS Product Memory candidates.
     * Never mutates locked drafts or fields in [SnapDraftResult.userEditedFields].
     */
    fun applyMemoryCandidateSelection(
        currentDraft: SnapDraftResult,
        selectedMemory: ProductMemoryEntry
    ): SnapDraftResult {
        if (currentDraft.confirmationState.isLockedForPayloadEdits) {
            return currentDraft
        }
        val edited = currentDraft.userEditedFields
        val updatedProvenance = buildMap {
            putAll(currentDraft.fieldProvenance)
            if (SmartSnapEditableField.TITLE !in edited) put(SmartSnapEditableField.TITLE, FieldProvenance.PRODUCT_MEMORY)
            if (SmartSnapEditableField.MERCHANT !in edited && selectedMemory.brand != null) {
                put(SmartSnapEditableField.MERCHANT, FieldProvenance.PRODUCT_MEMORY)
            }
            if (SmartSnapEditableField.AMOUNT !in edited && currentDraft.amountSource !in setOf(AmountSource.VISIBLE_PRICE, AmountSource.USER_ENTERED)) {
                put(SmartSnapEditableField.AMOUNT, FieldProvenance.PRODUCT_MEMORY)
            }
            if (SmartSnapEditableField.CATEGORY !in edited && selectedMemory.categoryName != null) {
                put(SmartSnapEditableField.CATEGORY, FieldProvenance.PRODUCT_MEMORY)
            }
            for (f in edited) put(f, FieldProvenance.USER_ENTERED)
        }

        val keepVisiblePrice = currentDraft.amountSource in setOf(AmountSource.VISIBLE_PRICE, AmountSource.USER_ENTERED) &&
            currentDraft.suggestedAmount != null &&
            currentDraft.suggestedAmount > 0L

        val newAmount = when {
            SmartSnapEditableField.AMOUNT in edited -> currentDraft.suggestedAmount
            keepVisiblePrice -> currentDraft.suggestedAmount
            else -> selectedMemory.lastConfirmedPrice
        }
        val newAmountSource = when {
            SmartSnapEditableField.AMOUNT in edited -> AmountSource.USER_ENTERED
            keepVisiblePrice -> currentDraft.amountSource
            else -> AmountSource.PERSONAL_HISTORY
        }
        val merchantPart = selectedMemory.lastMerchant?.let { " tại $it" }.orEmpty()
        val datePart = selectedMemory.lastPurchasedDateLabel?.let { " ngày $it" }.orEmpty()
        val sizePart = selectedMemory.packageSize?.let { " ($it)" }.orEmpty()

        return currentDraft.copy(
            analysisSource = AnalysisSource.HYBRID_LOCAL_MEMORY,
            analysisStatus = if (newAmount != null && newAmount > 0L) AnalysisStatus.SUCCESS else AnalysisStatus.PARTIAL,
            buddyState = if (newAmountSource == AmountSource.PERSONAL_HISTORY) BuddyState.NEEDS_USER_REVIEW else BuddyState.RECOGNIZED_SUCCESS,
            productName = selectedMemory.productName,
            extractedTitle = if (SmartSnapEditableField.TITLE in edited) currentDraft.extractedTitle else selectedMemory.productName,
            merchantName = if (SmartSnapEditableField.MERCHANT in edited) currentDraft.merchantName
            else (selectedMemory.lastMerchant ?: selectedMemory.brand ?: currentDraft.merchantName),
            suggestedAmount = newAmount,
            amountSource = newAmountSource,
            amountEvidenceNote = if (keepVisiblePrice || SmartSnapEditableField.AMOUNT in edited) currentDraft.amountEvidenceNote
                else "Nguồn giá: Giá mua lần trước · ${money(selectedMemory.lastConfirmedPrice)}$merchantPart$datePart.",
            historyHintAmount = selectedMemory.lastConfirmedPrice,
            historyHintDate = selectedMemory.lastPurchasedDateLabel,
            historyHintTitle = selectedMemory.productName,
            categoryId = if (SmartSnapEditableField.CATEGORY in edited) currentDraft.categoryId
            else (selectedMemory.categoryId ?: currentDraft.categoryId),
            categoryName = if (SmartSnapEditableField.CATEGORY in edited) currentDraft.categoryName
            else (selectedMemory.categoryName ?: currentDraft.categoryName),
            categoryLowConfidence = if (selectedMemory.categoryName != null) false else currentDraft.categoryLowConfidence,
            productBrand = selectedMemory.brand ?: currentDraft.productBrand,
            productVariant = selectedMemory.variant ?: currentDraft.productVariant,
            packageSize = selectedMemory.packageSize ?: currentDraft.packageSize,
            packageUnit = selectedMemory.packageUnit ?: currentDraft.packageUnit,
            hybridState = HybridRecognitionState.IDENTIFIED,
            fieldProvenance = updatedProvenance,
            matchedMemoryId = selectedMemory.memoryId,
            updatedAtMillis = System.currentTimeMillis()
        )
    }

    /**
     * Fuses validated Gemini structured output on top of Quick Scan + Product Memory.
     * - Strictly preserves [SnapDraftResult.userEditedFields].
     * - Refuses mutation if confirmation state is locked (CONFIRMING / OUTCOME_UNKNOWN / MEDIA_FINALIZATION_PENDING / CONFIRMED).
     * - Never auto-saves unconfirmed results into Product Memory.
     */
    suspend fun fuseWithGemini(
        existingDraft: SnapDraftResult,
        gemini: GeminiStructuredOutputDto,
        availableCategories: List<CategoryCandidate>,
        matchedMemory: ProductMemoryEntry? = null,
        providerType: String? = null,
        historyLookup: PersonalPurchaseHistoryLookup? = null
    ): SnapDraftResult {
        if (existingDraft.confirmationState.isLockedForPayloadEdits) {
            return existingDraft
        }

        val edited = existingDraft.userEditedFields
        val geminiName = gemini.productName?.trim()?.takeIf { it.isNotBlank() }
        val geminiBrand = gemini.brand?.trim()?.takeIf { it.isNotBlank() }
        val geminiVariant = gemini.variant?.trim()?.takeIf { it.isNotBlank() }
        val parsedGeminiSize = ProductScanParser.parsePackageSize(
            listOfNotNull(gemini.packageSize, gemini.packageUnit, geminiName).joinToString(" ")
        )
        val geminiSize = gemini.packageSize?.trim()?.takeIf { it.isNotBlank() } ?: parsedGeminiSize?.packageSize
        val geminiUnit = gemini.packageUnit?.trim()?.takeIf { it.isNotBlank() } ?: parsedGeminiSize?.packageUnit

        if (existingDraft.productFocus != null) {
            fun differs(local: String?, online: String?): Boolean {
                if (local.isNullOrBlank() || online.isNullOrBlank()) return false
                val nLocal = ReceiptScanParser.normalizeAsciiUpper(local)
                val nOnline = ReceiptScanParser.normalizeAsciiUpper(online)
                if (nLocal == nOnline) return false
                // Allow Gemini to refine an incomplete local OCR prefix when no barcode/brand was locked locally.
                if (existingDraft.barcodeValue == null && existingDraft.productBrand == null &&
                    nOnline.startsWith(nLocal)
                ) {
                    return false
                }
                return true
            }
            val localSize = ProductScanParser.parsePackageSize(
                listOfNotNull(existingDraft.packageSize, existingDraft.packageUnit).joinToString(" ")
            )
            val sizeConflict = localSize != null && parsedGeminiSize != null &&
                (localSize.unitFamily != parsedGeminiSize.unitFamily ||
                    kotlin.math.abs(localSize.normalizedBaseQuantity - parsedGeminiSize.normalizedBaseQuantity) > 0.001)
            if (differs(existingDraft.productName, geminiName) || differs(existingDraft.productBrand, geminiBrand) ||
                differs(existingDraft.productVariant, geminiVariant) || sizeConflict
            ) {
                val candidate = listOfNotNull(geminiName, geminiBrand, geminiVariant, geminiSize).distinct().joinToString(" · ")
                return existingDraft.copy(hybridState = HybridRecognitionState.AMBIGUOUS,
                    buddyState = BuddyState.NEEDS_USER_REVIEW, cloudProviderType = providerType,
                    evidenceNotes = existingDraft.evidenceNotes + "Kết quả AI khác thông tin cục bộ: $candidate. Hãy xác nhận thủ công.")
            }
        }

        val mergedName = geminiName ?: existingDraft.productName ?: existingDraft.extractedTitle
        val mergedBrand = geminiBrand ?: existingDraft.productBrand
        val mergedVariant = geminiVariant ?: existingDraft.productVariant
        val mergedSize = geminiSize ?: existingDraft.packageSize
        val mergedUnit = geminiUnit ?: existingDraft.packageUnit

        val syntheticExtraction = ProductScanExtraction(
            productName = mergedName,
            brandHint = mergedBrand,
            barcodeValue = existingDraft.barcodeValue,
            barcodeFormat = existingDraft.barcodeFormat,
            visibleUnitPrice = existingDraft.suggestedAmount?.takeIf { existingDraft.amountSource == AmountSource.VISIBLE_PRICE },
            conflictingPrices = existingDraft.conflictingAmounts,
            genericLabels = existingDraft.genericLabels,
            isGenericLabelOnly = mergedName == null,
            evidenceNotes = existingDraft.evidenceNotes,
            brand = mergedBrand,
            variant = mergedVariant,
            packageSize = mergedSize,
            packageUnit = mergedUnit,
            unitFamily = parsedGeminiSize?.unitFamily,
            normalizedUnitQuantityBase = parsedGeminiSize?.normalizedBaseQuantity
        )

        val (priceSuggestion, _) = PriceIntelligenceEngine.resolveForHybridProduct(
            accountKey = existingDraft.accountKey,
            extraction = syntheticExtraction,
            matchedMemory = matchedMemory,
            historyLookup = historyLookup,
            geminiPriceEvidence = gemini.visiblePriceEvidence
        )

        val categorySuggestion = com.moneylens.app.data.CategoryAutoMatcher.suggest(
            availableCategories = availableCategories,
            productName = mergedName,
            accountKey = existingDraft.accountKey,
            categoryHint = gemini.productCategoryHint,
            matchedMemoryCategoryName = matchedMemory?.categoryName
        )

        val updatedProvenance = buildMap {
            putAll(existingDraft.fieldProvenance)
            if (SmartSnapEditableField.TITLE !in edited && geminiName != null) {
                put(SmartSnapEditableField.TITLE, FieldProvenance.GEMINI_ASSIST)
            }
            if (SmartSnapEditableField.MERCHANT !in edited && geminiBrand != null) {
                put(SmartSnapEditableField.MERCHANT, FieldProvenance.GEMINI_ASSIST)
            }
            if (SmartSnapEditableField.AMOUNT !in edited && gemini.visiblePriceEvidence?.amountVnd != null &&
                existingDraft.amountSource != AmountSource.VISIBLE_PRICE
            ) {
                put(SmartSnapEditableField.AMOUNT, FieldProvenance.GEMINI_ASSIST)
            }
            if (SmartSnapEditableField.CATEGORY !in edited && categorySuggestion.categoryName != null) {
                put(
                    SmartSnapEditableField.CATEGORY,
                    if (gemini.productCategoryHint != null) FieldProvenance.GEMINI_ASSIST else FieldProvenance.LOCAL_OCR
                )
            }
            for (f in edited) put(f, FieldProvenance.USER_ENTERED)
        }

        val fusedTitle = if (SmartSnapEditableField.TITLE in edited) {
            existingDraft.extractedTitle
        } else {
            mergedName
        }

        val fusedAmount = if (SmartSnapEditableField.AMOUNT in edited) {
            existingDraft.suggestedAmount
        } else {
            priceSuggestion.amount ?: existingDraft.suggestedAmount
        }

        val fusedAmountSource = if (SmartSnapEditableField.AMOUNT in edited) {
            AmountSource.USER_ENTERED
        } else if (priceSuggestion.amount != null) {
            priceSuggestion.source
        } else {
            existingDraft.amountSource
        }

        val fusedHybridState = when {
            existingDraft.productFocus != null && mergedName != null -> HybridRecognitionState.PARTIALLY_IDENTIFIED
            mergedName != null && gemini.uncertainty.isEmpty() -> HybridRecognitionState.IDENTIFIED
            mergedName != null -> HybridRecognitionState.PARTIALLY_IDENTIFIED
            else -> existingDraft.hybridState ?: HybridRecognitionState.UNKNOWN
        }

        val fusedEvidenceNotes = buildList {
            addAll(existingDraft.evidenceNotes)
            addAll(gemini.evidence)
            addAll(gemini.warnings)
            gemini.uncertainty.forEach { add("Lưu ý AI: $it") }
            priceSuggestion.evidenceNote?.let { add(it) }
        }.distinct()

        val fused = existingDraft.copy(
            analysisSource = AnalysisSource.HYBRID_GEMINI_ASSIST,
            analysisStatus = if (fusedTitle != null && fusedAmount != null && fusedAmount > 0L) {
                AnalysisStatus.SUCCESS
            } else {
                AnalysisStatus.PARTIAL
            },
            buddyState = when {
                fusedTitle == null -> BuddyState.PRODUCT_NOT_IDENTIFIED
                fusedAmount == null -> BuddyState.PRICE_NOT_IDENTIFIED
                gemini.uncertainty.isNotEmpty() -> BuddyState.NEEDS_USER_REVIEW
                else -> BuddyState.RECOGNIZED_SUCCESS
            },
            productName = mergedName,
            extractedTitle = fusedTitle,
            merchantName = if (SmartSnapEditableField.MERCHANT in edited) existingDraft.merchantName
            else (existingDraft.merchantName ?: mergedBrand),
            suggestedAmount = fusedAmount,
            amountSource = fusedAmountSource,
            amountEvidenceNote = priceSuggestion.evidenceNote ?: existingDraft.amountEvidenceNote,
            categoryId = if (SmartSnapEditableField.CATEGORY in edited) existingDraft.categoryId
            else (categorySuggestion.categoryId ?: existingDraft.categoryId),
            categoryName = if (SmartSnapEditableField.CATEGORY in edited) existingDraft.categoryName
            else (categorySuggestion.categoryName ?: existingDraft.categoryName),
            categoryLowConfidence = if (SmartSnapEditableField.CATEGORY in edited) false else categorySuggestion.isLowConfidence,
            productBrand = mergedBrand,
            productVariant = mergedVariant,
            packageSize = mergedSize,
            packageUnit = mergedUnit,
            hybridState = fusedHybridState,
            fieldProvenance = updatedProvenance,
            cloudProviderType = providerType,
            evidenceNotes = fusedEvidenceNotes,
            updatedAtMillis = System.currentTimeMillis()
        )
        if (matchedMemory == null || fused.hybridState == HybridRecognitionState.AMBIGUOUS) return fused
        return applyMemoryCandidateSelection(fused, matchedMemory).copy(
            analysisSource = AnalysisSource.HYBRID_GEMINI_ASSIST
        )
    }
}
