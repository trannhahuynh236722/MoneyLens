package com.moneylens.app.data.smartsnap

import java.math.BigDecimal
import java.math.RoundingMode

enum class PriceObservationSource(val label: String) {
    RECEIPT_OBSERVED("Giá trên hóa đơn"),
    SHELF_LABEL_OBSERVED("Giá trên nhãn"),
    PERSONAL_HISTORY("Lịch sử mua cá nhân"),
    REFERENCE_ESTIMATE("Giá tham khảo"),
    USER_CONFIRMED("Người dùng xác nhận")
}

data class NormalizedPurchasePrice(val amount: BigDecimal, val unit: String)

data class PriceObservation(
    val observationId: String,
    val accountKey: String,
    val memoryId: String,
    val transactionId: Long?,
    val transactionItemId: Int?,
    val observedAtMillis: Long,
    val purchasedDateIso: String?,
    val merchant: String?,
    val quantity: BigDecimal?,
    val originalPrice: BigDecimal?,
    val packageSize: String?,
    val packageUnit: String?,
    val unitPrice: BigDecimal,
    val normalizedUnitPrice: NormalizedPurchasePrice?,
    val currency: String = "VND",
    val source: PriceObservationSource,
    val provenance: ReceiptFieldProvenance,
    val userEdited: Boolean = false,
    val deleted: Boolean = false
)

internal fun PriceObservation.isConfirmedVndPurchase(): Boolean =
    !deleted && (transactionId ?: 0) > 0 && transactionItemId == null && currency == "VND" &&
        unitPrice.signum() > 0 &&
        source in setOf(PriceObservationSource.USER_CONFIRMED, PriceObservationSource.RECEIPT_OBSERVED,
            PriceObservationSource.SHELF_LABEL_OBSERVED) &&
        provenance in setOf(ReceiptFieldProvenance.OBSERVED, ReceiptFieldProvenance.USER_CONFIRMED)

/** A current, account-scoped committed product transaction. */
internal data class ConfirmedProductTransaction(
    val id: Long, val title: String, val amount: BigDecimal, val date: String,
    val categoryId: Long? = null, val categoryName: String? = null
)

/** Local review evidence, kept out of the Phase 1 API payload. */
data class PurchasePriceEvidence(
    val source: PriceObservationSource,
    val provenance: ReceiptFieldProvenance,
    val expectedPrice: BigDecimal,
    val identityConfirmed: Boolean = true
)

internal fun normalizePurchasePrice(price: BigDecimal, size: String?): NormalizedPurchasePrice? {
    if (price.signum() <= 0 || size == null) return null
    val parsed = ProductScanParser.parsePackageSize(size) ?: return null
    val amount = Regex("^\\d+(?:\\.\\d+)?").find(parsed.packageSize)?.value?.toBigDecimalOrNull()
        ?: return null
    val (scale, unit) = when (parsed.packageUnit.lowercase()) {
        "ml" -> BigDecimal("0.001") to "L"
        "cl" -> BigDecimal("0.01") to "L"
        "dl" -> BigDecimal("0.1") to "L"
        "l" -> BigDecimal.ONE to "L"
        "mg" -> BigDecimal("0.000001") to "kg"
        "g" -> BigDecimal("0.001") to "kg"
        "kg" -> BigDecimal.ONE to "kg"
        else -> BigDecimal.ONE to parsed.packageUnit
    }
    return NormalizedPurchasePrice(price.divide(amount * scale, 2, RoundingMode.HALF_UP), unit)
}

internal fun meanPrice(prices: List<BigDecimal>, scale: Int = 2): BigDecimal? =
    prices.takeIf { it.isNotEmpty() }?.let {
        it.fold(BigDecimal.ZERO, BigDecimal::add).divide(it.size.toBigDecimal(), scale, RoundingMode.HALF_UP)
    }

internal val priceObservationOrder = compareByDescending<PriceObservation> {
    it.purchasedDateIso?.take(10) ?: java.time.Instant.ofEpochMilli(it.observedAtMillis)
        .atOffset(java.time.ZoneOffset.UTC).toLocalDate().toString()
}.thenByDescending { it.observedAtMillis }.thenByDescending { it.transactionId }
