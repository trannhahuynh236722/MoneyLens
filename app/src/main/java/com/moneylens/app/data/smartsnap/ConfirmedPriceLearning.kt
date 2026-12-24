package com.moneylens.app.data.smartsnap

import com.moneylens.app.ui.screens.transaction.TransactionItemUi
import java.math.BigDecimal

internal fun SnapDraftResult.confirmedPurchaseSource(): PriceObservationSource? = when {
    SmartSnapEditableField.AMOUNT in userEditedFields || amountSource == AmountSource.USER_ENTERED ->
        PriceObservationSource.USER_CONFIRMED
    amountSource == AmountSource.VISIBLE_PRICE -> PriceObservationSource.SHELF_LABEL_OBSERVED
    else -> null
}

internal data class ReviewedPrice(
    val lineIndex: Int?,
    val name: String,
    val price: BigDecimal,
    val source: PriceObservationSource,
    val provenance: ReceiptFieldProvenance,
    val quantity: BigDecimal?,
    val total: BigDecimal?,
    val barcode: String? = null,
    val barcodeFormat: String? = null,
    val brand: String? = null,
    val variant: String? = null,
    val packageSize: String? = null,
    val packageUnit: String? = null,
    val recognitionSource: String = "CONFIRMED_USER",
    val matchedMemoryId: String? = null,
    val categoryId: Long? = null,
    val categoryName: String? = null
) {
    fun isEligible(): Boolean = name.trim().length >= 2 && price.signum() > 0 &&
        !name.startsWith("Sản phẩm #") && !name.startsWith("Sản phẩm dòng") &&
        name != "Sản phẩm chụp lẻ" &&
        (quantity == null || quantity.signum() > 0) && (total == null || total.signum() >= 0) &&
        source in setOf(PriceObservationSource.RECEIPT_OBSERVED, PriceObservationSource.SHELF_LABEL_OBSERVED,
            PriceObservationSource.USER_CONFIRMED) &&
        provenance in setOf(ReceiptFieldProvenance.OBSERVED, ReceiptFieldProvenance.USER_CONFIRMED)

    fun matches(items: List<TransactionItemUi>, title: String, amount: BigDecimal): Boolean {
        val index = lineIndex ?: return title.trim() == name.trim() && amount.compareTo(price) == 0
        val item = items.getOrNull(index) ?: return false
        return item.itemName.trim() == name.trim() && item.unitPrice?.compareTo(price) == 0
    }
}

internal fun SnapDraftResult.reviewedPrices(
    items: List<TransactionItemUi>, title: String, amount: BigDecimal,
    categoryId: Long? = null, categoryName: String? = null
): List<ReviewedPrice> {
    if (resolvedSourceType in setOf(SmartSnapSourceType.PRODUCT_SCAN, SmartSnapSourceType.BARCODE_SCAN)) {
        if (items.isNotEmpty()) return emptyList()
        val source = confirmedPurchaseSource() ?: return emptyList()
        val titleEvidence = fieldProvenance[SmartSnapEditableField.TITLE]
        val hasReviewedIdentity = SmartSnapEditableField.TITLE in userEditedFields ||
            (matchedMemoryId != null && title.trim() == productName?.trim() &&
                titleEvidence == FieldProvenance.PRODUCT_MEMORY) ||
            (source == PriceObservationSource.USER_CONFIRMED &&
                title.trim() == productName?.trim() && !productBrand.isNullOrBlank() &&
                !productVariant.isNullOrBlank() &&
                ProductScanParser.parsePackageSize(listOfNotNull(packageSize, packageUnit).joinToString(" ")) != null &&
                fieldProvenance[SmartSnapEditableField.TITLE] == FieldProvenance.GEMINI_ASSIST &&
                hybridState != HybridRecognitionState.AMBIGUOUS) ||
            (titleEvidence in setOf(FieldProvenance.LOCAL_OCR, FieldProvenance.BARCODE) &&
                title.trim() == productName?.trim() &&
                hybridState !in setOf(HybridRecognitionState.AMBIGUOUS, HybridRecognitionState.UNKNOWN,
                    HybridRecognitionState.IMAGE_QUALITY_INSUFFICIENT))
        if (!hasReviewedIdentity || suggestedAmount?.toBigDecimal()?.compareTo(amount) != 0) return emptyList()
        val provenance = if (source == PriceObservationSource.USER_CONFIRMED) {
            ReceiptFieldProvenance.USER_CONFIRMED
        } else ReceiptFieldProvenance.OBSERVED
        return listOf(ReviewedPrice(null, title.trim(), amount, source, provenance, BigDecimal.ONE, amount,
            barcodeValue, barcodeFormat, productBrand, productVariant, packageSize, packageUnit,
            analysisSource.name, matchedMemoryId, categoryId, categoryName)).filter { it.isEligible() }
    }
    if (resolvedSourceType !in setOf(SmartSnapSourceType.BASKET_SCAN, SmartSnapSourceType.RECEIPT_SCAN)) {
        return emptyList()
    }
    return items.mapIndexedNotNull { index, item ->
        val evidence = purchasePriceEvidence?.get(index) ?: return@mapIndexedNotNull null
        val price = item.unitPrice ?: return@mapIndexedNotNull null
        if (!evidence.identityConfirmed || price.compareTo(evidence.expectedPrice) != 0 ||
            transactionItems?.getOrNull(index)?.itemName?.trim() != item.itemName.trim()
        ) return@mapIndexedNotNull null
        ReviewedPrice(index, item.itemName.trim(), price, evidence.source, evidence.provenance,
            item.quantity, item.lineTotal).takeIf { it.isEligible() }
    }
}

