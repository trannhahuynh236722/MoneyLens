package com.moneylens.app.data.smartsnap

import java.math.BigDecimal

data class HistoricalPurchaseRecord(
    val title: String,
    val merchant: String?,
    val amount: Long,
    val dateLabel: String,
    val accountKey: String
)

interface PersonalPurchaseHistoryLookup {
    fun findBestMatch(
        accountKey: String,
        productName: String?,
        merchantName: String?,
        barcodeValue: String?
    ): HistoricalPurchaseRecord?
}

/**
 * In-memory scoped lookup strictly partitioned by [accountKey].
 * Local mode only queries local TransactionStore items; remote account mode only queries
 * that remote account's fetched transactions. Never merges local and remote sources.
 */
class ScopedPurchaseHistoryLookup(
    private val accountKey: String,
    private val records: List<HistoricalPurchaseRecord>
) : PersonalPurchaseHistoryLookup {

    override fun findBestMatch(
        accountKey: String,
        productName: String?,
        merchantName: String?,
        barcodeValue: String?
    ): HistoricalPurchaseRecord? {
        if (accountKey != this.accountKey) return null
        val normalizedBarcode = barcodeValue?.trim()?.lowercase()?.takeIf { it.length >= 6 }
        val normalizedProductFull = productName?.let { ReceiptScanParser.normalizeAsciiUpper(it).trim() }?.takeIf { it.isNotEmpty() }
        val productTokens = productName?.let { meaningfulTokens(it) }.orEmpty()
        val merchantTokens = merchantName?.let { meaningfulTokens(it) }.orEmpty()
        if (normalizedBarcode == null && normalizedProductFull == null && productTokens.isEmpty() && merchantTokens.isEmpty()) {
            return null
        }

        var bestRecord: HistoricalPurchaseRecord? = null
        var bestScore = 0
        for (record in records) {
            if (record.accountKey != accountKey || record.amount <= 0L) continue
            val recordTitleNorm = ReceiptScanParser.normalizeAsciiUpper(record.title).trim()
            val recordTokens = tokenize(record.title) + tokenize(record.merchant.orEmpty())
            val recordMeaningful = meaningfulTokens(record.title) + meaningfulTokens(record.merchant.orEmpty())

            // Priority 1: Exact barcode token match
            if (normalizedBarcode != null && recordTokens.any { it == normalizedBarcode }) {
                return record
            }

            // Priority 2: Exact normalized title match
            if (normalizedProductFull != null && recordTitleNorm == normalizedProductFull) {
                return record
            }

            // Priority 3: >= 2 overlapping meaningful tokens (with at least 1 product token if productName provided)
            val productOverlap = productTokens.count { q -> recordMeaningful.any { r -> r == q } }
            val merchantOverlap = merchantTokens.count { q -> recordMeaningful.any { r -> r == q } }
            val totalOverlap = productOverlap + merchantOverlap
            val meetsThreshold = if (productTokens.isNotEmpty()) {
                productOverlap >= 1 && totalOverlap >= 2
            } else {
                merchantOverlap >= 2
            }
            if (meetsThreshold && totalOverlap > bestScore) {
                bestScore = totalOverlap
                bestRecord = record
            }
        }
        return bestRecord
    }

    private fun tokenize(text: String): List<String> =
        ReceiptScanParser.normalizeAsciiUpper(text)
            .lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 }

    private fun meaningfulTokens(text: String): Set<String> =
        tokenize(text).filterTo(LinkedHashSet()) { it !in STOP_WORDS }

    private companion object {
        val STOP_WORDS = setOf(
            "sua", "nuoc", "banh", "goi", "chai", "hop", "mua", "hang",
            "san", "pham", "loai", "tui", "thung", "lon", "vien", "cai",
            "combo", "set", "giao", "dich", "hoa", "don", "kem", "bot",
            "dau", "tra", "ca", "phe", "com", "thit", "rau", "cu", "qua"
        )
    }
}

/**
 * Implements SS-02 Price Intelligence Rules A..E and strict User Override Protection:
 * A. Receipt total
 * B. Visible price on product/tag (unit price only; never multiplies assumed quantity)
 * C. Personal purchase history (same account only, shows timestamp + source, never forces live shelf price)
 * D. Reference price placeholder (via ReferencePriceProvider; returns null in SS-02)
 * E. Unknown price (null / blank input, never 0 or random placeholder)
 */
object PriceIntelligenceEngine {
    data class PackageValue(val size: String, val price: NormalizedPurchasePrice)

    data class PurchaseSummary(
        val latest: PriceObservation?,
        val previous: PriceObservation?,
        val averagePurchasePrice: BigDecimal?,
        val averageNormalizedPrice: NormalizedPurchasePrice?,
        val trend: Trend?,
        val comparablePackages: List<PackageValue>
    ) {
        val bestValue: PackageValue?
            get() {
                val ranked = comparablePackages.sortedBy { it.price.amount }
                return ranked.firstOrNull()?.takeIf {
                    ranked.size >= 2 && it.price.amount < ranked[1].price.amount
                }
            }
    }

    enum class Trend { INCREASED, DECREASED, STABLE }

    fun summarizePurchases(entry: ProductMemoryEntry, entries: List<ProductMemoryEntry>): PurchaseSummary {
        val history = entry.activeObservations.filter { it.currency == "VND" }
        val latest = history.firstOrNull()
        val previous = history.getOrNull(1)
        val currentUnit = latest?.normalizedUnitPrice?.unit
        val currentPackage = latest?.packageSize
        val samePackage = history.filter { it.packageSize == currentPackage }
        val normalized = samePackage.mapNotNull { it.normalizedUnitPrice?.takeIf { price -> price.unit == currentUnit } }
        val mean = meanPrice(normalized.map { it.amount })
        val trend = if (normalized.size >= 2) {
            val comparison = normalized[0].amount.compareTo(normalized[1].amount)
            when {
                comparison > 0 -> Trend.INCREASED
                comparison < 0 -> Trend.DECREASED
                else -> Trend.STABLE
            }
        } else null
        val comparables = if (currentUnit == null) emptyList() else {
            (listOf(entry) + entries).distinctBy { it.memoryId }
                .filter { it.accountKey == entry.accountKey && comparisonIdentity(it) == comparisonIdentity(entry) }
                .mapNotNull { candidate ->
                    val observation = candidate.activeObservations.firstOrNull { it.currency == latest?.currency }
                        ?: return@mapNotNull null
                    val size = observation.packageSize ?: return@mapNotNull null
                    val price = observation.normalizedUnitPrice?.takeIf { it.unit == currentUnit }
                        ?: return@mapNotNull null
                    PackageValue(size, price)
                }
                .distinctBy { it.size }
        }
        return PurchaseSummary(latest, previous, meanPrice(samePackage.map { it.unitPrice }),
            if (mean != null && currentUnit != null) NormalizedPurchasePrice(mean, currentUnit) else null,
            trend, comparables)
    }

    private fun comparisonIdentity(entry: ProductMemoryEntry): List<String> {
        var name = ReceiptScanParser.normalizeAsciiUpper(entry.productName)
        val parsed = entry.packageSize?.let(ProductScanParser::parsePackageSize)
        if (parsed != null) {
            val normalizedSize = ReceiptScanParser.normalizeAsciiUpper(parsed.packageSize)
            val sizePattern = normalizedSize.filterNot(Char::isWhitespace)
                .map { Regex.escape(it.toString()) }.joinToString("\\s*")
            name = name.replace(Regex("(?<!\\w)$sizePattern(?!\\w)"), " ")
        }
        return listOf(name, entry.brand.orEmpty(), entry.variant.orEmpty()).map {
            ReceiptScanParser.normalizeAsciiUpper(it).trim().replace(Regex("\\s+"), " ")
        }
    }

    suspend fun resolveForReceipt(
        extraction: ReceiptScanExtraction
    ): PriceIntelligenceSuggestion {
        if (extraction.conflictingTotals.isNotEmpty()) {
            return PriceIntelligenceSuggestion(
                amount = null,
                source = AmountSource.UNKNOWN,
                conflictingCandidates = extraction.conflictingTotals,
                evidenceNote = "Hóa đơn có nhiều mức tổng khác nhau; vui lòng chọn hoặc nhập số tiền chính xác."
            )
        }
        val total = extraction.totalAmount
        if (total != null && total > 0L) {
            return PriceIntelligenceSuggestion(
                amount = total,
                source = AmountSource.RECEIPT_TOTAL,
                evidenceNote = "Tổng thanh toán đọc từ hóa đơn."
            )
        }
        return PriceIntelligenceSuggestion(
            amount = null,
            source = AmountSource.UNKNOWN,
            evidenceNote = "Không thấy tổng thanh toán rõ trên hóa đơn; vui lòng nhập số tiền."
        )
    }

    suspend fun resolveForProduct(
        accountKey: String,
        extraction: ProductScanExtraction,
        historyLookup: PersonalPurchaseHistoryLookup?,
        referencePriceProvider: ReferencePriceProvider = NoOpReferencePriceProvider
    ): PriceIntelligenceSuggestion {
        // Conflicting visible prices -> require explicit user choice/entry
        if (extraction.conflictingPrices.isNotEmpty()) {
            return PriceIntelligenceSuggestion(
                amount = null,
                source = AmountSource.UNKNOWN,
                conflictingCandidates = extraction.conflictingPrices,
                evidenceNote = "Có nhiều giá trên ảnh (${extraction.conflictingPrices.joinToString(", ")}); vui lòng chọn hoặc nhập giá."
            )
        }

        // B. Visible price (unit price only; never multiply by guessed quantity)
        val visible = extraction.visibleUnitPrice
        if (visible != null && visible > 0L) {
            val historyMatch = historyLookup?.findBestMatch(
                accountKey = accountKey,
                productName = extraction.productName,
                merchantName = extraction.brandHint,
                barcodeValue = extraction.barcodeValue
            )
            return PriceIntelligenceSuggestion(
                amount = visible,
                source = AmountSource.VISIBLE_PRICE,
                isUnitPriceOnly = true,
                historyTimestampLabel = historyMatch?.dateLabel,
                historyItemTitle = historyMatch?.title,
                evidenceNote = "Giá nhìn thấy trên ảnh (đơn giá). Nếu mua nhiều món, hãy điều chỉnh lại."
            )
        }

        // C. Personal purchase history (same account only; labeled clearly as past purchase reference)
        val historyMatch = historyLookup?.findBestMatch(
            accountKey = accountKey,
            productName = extraction.productName,
            merchantName = extraction.brandHint,
            barcodeValue = extraction.barcodeValue
        )
        if (historyMatch != null && historyMatch.amount > 0L) {
            return PriceIntelligenceSuggestion(
                amount = historyMatch.amount,
                source = AmountSource.PERSONAL_HISTORY,
                historyTimestampLabel = historyMatch.dateLabel,
                historyItemTitle = historyMatch.title,
                evidenceNote = "Gợi ý từ lịch sử mua của bạn (${historyMatch.title}, ngày ${historyMatch.dateLabel}); hãy xác nhận giá lần mua này."
            )
        }

        // D. Reference price interface (disabled/null in SS-02)
        val query = extraction.productName ?: extraction.barcodeValue
        if (!query.isNullOrBlank()) {
            val ref = referencePriceProvider.lookupReferencePrice(query, extraction.barcodeValue)
            if (ref != null && ref.amount != null && ref.amount > 0L) {
                return ref
            }
        }

        // E. Unknown price -> blank, never 0 or random
        return PriceIntelligenceSuggestion(
            amount = null,
            source = AmountSource.UNKNOWN,
            evidenceNote = "Không thấy giá trên ảnh và chưa có trong lịch sử mua. Vui lòng nhập số tiền."
        )
    }

    fun comparePackageSizes(
        currentPackageSize: String?,
        memoryEntry: ProductMemoryEntry?
    ): UnitComparisonResult {
        if (memoryEntry == null) return UnitComparisonResult.UNKNOWN
        val currentParsed = ProductScanParser.parsePackageSize(currentPackageSize)
        val memQty = memoryEntry.normalizedUnitQuantityBase
        val memFamily = memoryEntry.unitFamily
        if (currentParsed == null || memQty == null || memFamily == null) {
            return UnitComparisonResult.UNKNOWN
        }
        if (currentParsed.unitFamily != memFamily) {
            return UnitComparisonResult.INCOMPATIBLE_OR_DIFFERENT_SIZE
        }
        val diff = kotlin.math.abs(currentParsed.normalizedBaseQuantity - memQty)
        return if (diff <= 0.000001) {
            UnitComparisonResult.COMPARABLE_EXACT
        } else {
            UnitComparisonResult.INCOMPATIBLE_OR_DIFFERENT_SIZE
        }
    }

    /**
     * Hybrid V2 Price Memory resolution combining visible shelf/tag prices,
     * Gemini visible price evidence (if any), and personal Product Memory with strict unit-compatibility guards.
     */
    suspend fun resolveForHybridProduct(
        accountKey: String,
        extraction: ProductScanExtraction,
        matchedMemory: ProductMemoryEntry?,
        historyLookup: PersonalPurchaseHistoryLookup?,
        geminiPriceEvidence: GeminiVisiblePriceEvidenceDto? = null,
        referencePriceProvider: ReferencePriceProvider = NoOpReferencePriceProvider
    ): Pair<PriceIntelligenceSuggestion, UnitComparisonResult> {
        val unitCmp = comparePackageSizes(extraction.packageSize, matchedMemory)

        if (extraction.conflictingPrices.isNotEmpty()) {
            return PriceIntelligenceSuggestion(
                amount = null,
                source = AmountSource.UNKNOWN,
                conflictingCandidates = extraction.conflictingPrices,
                evidenceNote = "Có nhiều giá trên ảnh (${extraction.conflictingPrices.joinToString(", ")}); vui lòng chọn hoặc nhập giá."
            ) to unitCmp
        }

        // Priority 1: Visible unit price from on-device OCR or validated Gemini visible price evidence
        val visiblePrice = extraction.visibleUnitPrice
            ?: geminiPriceEvidence?.amountVnd?.takeIf { it > 0L && geminiPriceEvidence.isUnitPriceOnly }
        if (visiblePrice != null && visiblePrice > 0L) {
            val deltaNote = buildMemoryComparisonNote(visiblePrice, matchedMemory, unitCmp)
            return PriceIntelligenceSuggestion(
                amount = visiblePrice,
                source = AmountSource.VISIBLE_PRICE,
                isUnitPriceOnly = geminiPriceEvidence?.isUnitPriceOnly ?: true,
                historyTimestampLabel = matchedMemory?.lastPurchasedDateLabel,
                historyItemTitle = matchedMemory?.productName,
                evidenceNote = deltaNote ?: "Giá nhìn thấy trên ảnh (đơn giá). Nếu mua nhiều món, hãy điều chỉnh lại."
            ) to unitCmp
        }

        // Priority 2: Confirmed Product Memory price (ONLY if package sizes are compatible or unknown-not-conflicting)
        if (matchedMemory != null && matchedMemory.lastConfirmedPrice > 0L) {
            if (unitCmp == UnitComparisonResult.INCOMPATIBLE_OR_DIFFERENT_SIZE) {
                return PriceIntelligenceSuggestion(
                    amount = null,
                    source = AmountSource.UNKNOWN,
                    historyTimestampLabel = matchedMemory.lastPurchasedDateLabel,
                    historyItemTitle = matchedMemory.productName,
                    evidenceNote = "Bạn từng mua ${matchedMemory.productName} (${matchedMemory.packageSize ?: "?"}) giá ${matchedMemory.lastConfirmedPrice}đ, nhưng quy cách lần này khác (${extraction.packageSize ?: "?"}) nên mình không tự áp giá cũ."
                ) to unitCmp
            }
            val merchantText = matchedMemory.lastMerchant?.let { " tại $it" }.orEmpty()
            val dateText = matchedMemory.lastPurchasedDateLabel?.let { " ngày $it" }.orEmpty()
            return PriceIntelligenceSuggestion(
                amount = matchedMemory.lastConfirmedPrice,
                source = AmountSource.PERSONAL_HISTORY,
                historyTimestampLabel = matchedMemory.lastPurchasedDateLabel,
                historyItemTitle = matchedMemory.productName,
                evidenceNote = "Giá gần nhất từ Bộ nhớ sản phẩm: ${matchedMemory.lastConfirmedPrice}đ$merchantText$dateText (TB ${matchedMemory.averageConfirmedPrice}đ qua ${matchedMemory.priceObservationCount} lần)."
            ) to unitCmp
        }

        return resolveForProduct(accountKey, extraction, null, referencePriceProvider) to unitCmp
    }

    private fun buildMemoryComparisonNote(
        visiblePrice: Long,
        memory: ProductMemoryEntry?,
        unitCmp: UnitComparisonResult
    ): String? {
        if (memory == null || memory.lastConfirmedPrice <= 0L) return null
        if (unitCmp == UnitComparisonResult.INCOMPATIBLE_OR_DIFFERENT_SIZE) {
            return "Giá trên ảnh là ${visiblePrice}đ (${memory.packageSize ?: "quy cách khác"} trước đây là ${memory.lastConfirmedPrice}đ — khác dung tích/trọng lượng nên không so sánh trực tiếp)."
        }
        val diff = visiblePrice - memory.lastConfirmedPrice
        val dateText = memory.lastPurchasedDateLabel?.let { " ngày $it" }.orEmpty()
        return when {
            diff == 0L -> "Giá trên ảnh ${visiblePrice}đ khớp với lần mua gần nhất$dateText."
            diff > 0L -> "Giá trên ảnh ${visiblePrice}đ cao hơn ${diff}đ so với lần mua gần nhất (${memory.lastConfirmedPrice}đ$dateText)."
            else -> "Giá trên ảnh ${visiblePrice}đ rẻ hơn ${-diff}đ so với lần mua gần nhất (${memory.lastConfirmedPrice}đ$dateText)."
        }
    }

    /**
     * Merges a newly produced Quick Scan result onto an existing draft while strictly
     * preserving any field already edited by the user ([SnapDraftResult.userEditedFields]).
     */
    fun mergePreservingUserEdits(
        existing: SnapDraftResult,
        freshAnalysis: SnapDraftResult
    ): SnapDraftResult {
        val priorReceipt = existing.receiptAnalysis
        val reviewedReceipt = if (priorReceipt?.itemsEdited == true) {
            // Keep the reviewed draft if OCR cannot establish a receipt on the new pass.
            freshAnalysis.receiptAnalysis?.takeIf { it.isReceipt }
                ?.withReviewedItems(priorReceipt.lineItems, priorReceipt.uncertainLines.orEmpty())
                ?: priorReceipt
        } else null
        val edited = existing.userEditedFields
        val mergedReceipt = (reviewedReceipt ?: freshAnalysis.receiptAnalysis)?.let { receipt ->
            if (SmartSnapEditableField.AMOUNT in edited) {
                receipt.copy(confirmedAmountVnd = priorReceipt?.confirmedAmountVnd)
            } else receipt
        }
        val mergedProvenance = buildMap {
            putAll(freshAnalysis.fieldProvenance)
            for (field in edited) {
                put(field, FieldProvenance.USER_ENTERED)
            }
        }
        return freshAnalysis.copy(
            receiptAnalysis = mergedReceipt,
            transactionItems = reviewedReceipt?.lineItems?.map { it.toTransactionItem() } ?: freshAnalysis.transactionItems,
            receiptBreakdown = reviewedReceipt?.transactionBreakdown() ?: freshAnalysis.receiptBreakdown,
            purchasePriceEvidence = reviewedReceipt?.purchaseEvidence() ?: freshAnalysis.purchasePriceEvidence,
            draftUuid = existing.draftUuid,
            accountKey = existing.accountKey,
            extractedTitle = if (SmartSnapEditableField.TITLE in edited) existing.extractedTitle else freshAnalysis.extractedTitle,
            merchantName = if (SmartSnapEditableField.MERCHANT in edited) existing.merchantName else freshAnalysis.merchantName,
            suggestedAmount = if (SmartSnapEditableField.AMOUNT in edited) existing.suggestedAmount else freshAnalysis.suggestedAmount,
            amountSource = if (SmartSnapEditableField.AMOUNT !in edited) freshAnalysis.amountSource
            else if (existing.suggestedAmount == null) AmountSource.UNKNOWN else AmountSource.USER_ENTERED,
            categoryId = if (SmartSnapEditableField.CATEGORY in edited) existing.categoryId else freshAnalysis.categoryId,
            categoryName = if (SmartSnapEditableField.CATEGORY in edited) existing.categoryName else freshAnalysis.categoryName,
            categoryLowConfidence = if (SmartSnapEditableField.CATEGORY in edited) false else freshAnalysis.categoryLowConfidence,
            remoteWalletId = if (SmartSnapEditableField.WALLET in edited) existing.remoteWalletId else freshAnalysis.remoteWalletId,
            localWalletId = if (SmartSnapEditableField.WALLET in edited) existing.localWalletId else freshAnalysis.localWalletId,
            transactionDateIso = if (SmartSnapEditableField.DATE in edited) existing.transactionDateIso else freshAnalysis.transactionDateIso,
            note = if (SmartSnapEditableField.NOTE in edited) existing.note else freshAnalysis.note,
            userEditedFields = edited,
            fieldProvenance = mergedProvenance,
            confirmationState = existing.confirmationState,
            pendingIdempotencyKey = existing.pendingIdempotencyKey,
            confirmedTransactionId = existing.confirmedTransactionId,
            confirmedSnapId = existing.confirmedSnapId,
            createdAtMillis = existing.createdAtMillis,
            updatedAtMillis = System.currentTimeMillis()
        )
    }
}

/** Product photo suggestions need exact identity, not brand-token overlap. */
internal fun PersonalPurchaseHistoryLookup.onlyExactProductHistory(): PersonalPurchaseHistoryLookup {
    val lookup = this
    return object : PersonalPurchaseHistoryLookup {
        override fun findBestMatch(accountKey: String, productName: String?, merchantName: String?, barcodeValue: String?): HistoricalPurchaseRecord? {
            val record = lookup.findBestMatch(accountKey, productName, null, barcodeValue) ?: return null
            val exactTitle = !productName.isNullOrBlank() &&
                ReceiptScanParser.normalizeAsciiUpper(productName.trim()) == ReceiptScanParser.normalizeAsciiUpper(record.title.trim())
            val exactBarcode = !barcodeValue.isNullOrBlank() &&
                (record.title + " " + record.merchant.orEmpty()).split(Regex("""\W+""")).any { it == barcodeValue }
            return record.takeIf { exactTitle || exactBarcode }
        }
    }
}
