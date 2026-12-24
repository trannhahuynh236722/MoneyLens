package com.moneylens.app.ui.screens.transaction

import java.math.BigDecimal

data class TransactionItemUi(
    val itemName: String,
    val unit: String? = null,
    val quantity: BigDecimal? = null,
    val unitPrice: BigDecimal? = null,
    val lineTotal: BigDecimal? = null,
    val discountAmount: BigDecimal? = null
)

data class ReceiptBreakdownUi(
    val subtotalAmount: BigDecimal?,
    val discountAmount: BigDecimal?,
    val taxAmount: BigDecimal?,
    val vatMode: String
) {
    fun reconcile(items: List<TransactionItemUi>): BigDecimal? {
        if (items.isEmpty() || items.any { it.lineTotal == null }) return null
        if (vatMode == "UNKNOWN" && (taxAmount?.signum() ?: 0) > 0) return null
        val discount = discountAmount ?: BigDecimal.ZERO
        val exclusiveTax = if (vatMode == "EXCLUSIVE") taxAmount ?: BigDecimal.ZERO else BigDecimal.ZERO
        return items.fold(BigDecimal.ZERO) { sum, item -> sum.add(requireNotNull(item.lineTotal)) }
            .subtract(discount).add(exclusiveTax)
    }
}

enum class TransactionTypeUi {
    INCOME,
    EXPENSE
}

enum class TransactionViewMode {
    LIST,
    VISUAL
}

data class TransactionUi(
    val id: Long,
    val title: String,
    val category: String,
    val amount: Long,
    val type: TransactionTypeUi,
    val dateLabel: String,
    val time: String,
    val merchant: String? = null,
    val iconKey: String,
    val hasImage: Boolean = false,
    val note: String? = null,
    val idempotencyKey: String? = null,
    val items: List<TransactionItemUi> = emptyList(),
    val receiptBreakdown: ReceiptBreakdownUi? = null
) {
    val itemTotalWarning: String?
        get() {
            if (items.isEmpty() || items.any { it.lineTotal == null }) return null
            val total = if (receiptBreakdown == null) {
                items.fold(BigDecimal.ZERO) { sum, item -> sum.add(requireNotNull(item.lineTotal)) }
            } else {
                receiptBreakdown.reconcile(items) ?: return null
            }
            return if (total.compareTo(amount.toBigDecimal()) != 0) "CONFIRMED_TOTAL_DIFFERS" else null
        }
}

fun TransactionUi.displayTitle(): String =
    title.trim().ifBlank { category.trim().ifBlank { "Giao dịch" } }
