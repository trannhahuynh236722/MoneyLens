package com.moneylens.app.data.smartsnap

import kotlin.math.abs
import com.moneylens.app.data.smartsnap.ReceiptScanParser.Role
import java.math.BigDecimal
import java.math.RoundingMode

enum class ReceiptFieldProvenance {
    OBSERVED,
    DERIVED,
    USER_CONFIRMED,
    UNKNOWN
}

enum class VatMode {
    NONE,
    INCLUSIVE,
    EXCLUSIVE,
    UNKNOWN
}

data class ReceiptLineItem(
    val lineIndex: Int,
    val name: String,
    val quantity: Int = 1,
    val unitPriceVnd: Long? = null,
    val lineTotalVnd: Long? = null,
    val discountVnd: Long? = null,
    val provenance: ReceiptFieldProvenance = ReceiptFieldProvenance.OBSERVED,
    val rawLine: String = "",
    val observedQuantity: BigDecimal? = quantity.toBigDecimal(),
    val unit: String? = null
) {
    val netLineTotalVnd: Long?
        get() {
            val gross = lineTotalVnd ?: unitPriceVnd?.let { it * quantity.coerceAtLeast(1) } ?: return null
            val disc = discountVnd?.coerceAtLeast(0L) ?: 0L
            return (gross - disc).coerceAtLeast(0L)
        }

    fun toTransactionItem() = com.moneylens.app.ui.screens.transaction.TransactionItemUi(
        itemName = name,
        unit = unit,
        quantity = observedQuantity,
        unitPrice = unitPriceVnd?.toBigDecimal(),
        lineTotal = netLineTotalVnd?.toBigDecimal(),
        discountAmount = discountVnd?.toBigDecimal()
    )
}

data class ReceiptReconciliationResult(
    val itemsSumVnd: Long,
    val subtotalVnd: Long?,
    val discountVnd: Long?,
    val taxVnd: Long?,
    val vatMode: VatMode,
    val computedExpectedTotalVnd: Long?,
    val printedTotalVnd: Long?,
    val discrepancyVnd: Long?,
    val isReconciled: Boolean,
    val statusMessageVi: String
)

data class UncertainReceiptLine(val lineIndex: Int, val rawLine: String, val amountVnd: Long?, val reason: String)

enum class ReceiptRecognition(val labelVi: String) {
    UNRECOGNIZED("Chưa nhận diện được hóa đơn"),
    PARTIAL("Đọc được một phần hóa đơn"),
    TOTAL_READ("Đọc được tổng thanh toán"),
    ITEMS_NEED_REVIEW("Chi tiết mặt hàng cần kiểm tra"),
    TOTAL_MISMATCH("Tổng tiền không khớp"),
    MATCHED("Tổng thanh toán khớp chi tiết")
}

data class SmartReceiptResult(
    val merchant: String?,
    val date: String?,
    val lineItems: List<ReceiptLineItem>,
    val subtotalVnd: Long?,
    val discountVnd: Long?,
    val taxVnd: Long?,
    val vatMode: VatMode,
    val totalVnd: Long?,
    val totalProvenance: ReceiptFieldProvenance,
    val conflictingTotals: List<Long>,
    val reconciliation: ReceiptReconciliationResult,
    val ocrSuspectedMissingDigits: List<String>,
    val evidenceNotes: List<String>,
    val rawText: String,
    val isReceipt: Boolean = false,
    val uncertainLines: List<UncertainReceiptLine>? = null,
    val confirmedAmountVnd: Long? = null,
    val itemsEdited: Boolean = false,
    val document: ReceiptDocument? = null
) {
    val documentClass: ReceiptDocument get() = document ?: when {
        !isReceipt -> ReceiptDocument.UNRECOGNIZED
        reconciliation.printedTotalVnd == null -> ReceiptDocument.INCOMPLETE
        else -> ReceiptDocument.CLEAR
    }

    val uncertainSumVnd: Long get() = uncertainLines.orEmpty().sumOf { it.amountVnd ?: 0L }

    val recognition: ReceiptRecognition get() = when {
        !isReceipt -> ReceiptRecognition.UNRECOGNIZED
        conflictingTotals.isNotEmpty() || (reconciliation.discrepancyVnd ?: 0L) != 0L -> ReceiptRecognition.TOTAL_MISMATCH
        uncertainLines.orEmpty().isNotEmpty() || ocrSuspectedMissingDigits.isNotEmpty() -> ReceiptRecognition.ITEMS_NEED_REVIEW
        reconciliation.printedTotalVnd != null && lineItems.isNotEmpty() && reconciliation.isReconciled -> ReceiptRecognition.MATCHED
        reconciliation.printedTotalVnd != null -> ReceiptRecognition.TOTAL_READ
        else -> ReceiptRecognition.PARTIAL
    }

    fun withReviewedItems(items: List<ReceiptLineItem>, pending: List<UncertainReceiptLine>): SmartReceiptResult {
        val printed = reconciliation.printedTotalVnd
        val updated = SmartReceiptEngine.reconcile(items, subtotalVnd, discountVnd, taxVnd, vatMode, printed)
        val total = if (conflictingTotals.isEmpty()) printed else null
        return copy(
            lineItems = items,
            uncertainLines = pending,
            ocrSuspectedMissingDigits = ocrSuspectedMissingDigits.filter { line -> pending.any { it.rawLine == line } },
            itemsEdited = true,
            totalVnd = total,
            totalProvenance = when {
                total == null -> ReceiptFieldProvenance.UNKNOWN
                printed != null -> ReceiptFieldProvenance.OBSERVED
                else -> ReceiptFieldProvenance.DERIVED
            },
            reconciliation = updated
        )
    }

    fun purchaseEvidence(): Map<Int, PurchasePriceEvidence> = lineItems.mapIndexedNotNull { index, item ->
        item.unitPriceVnd?.takeIf { it > 0 && item.provenance == ReceiptFieldProvenance.OBSERVED }
            ?.let { index to PurchasePriceEvidence(PriceObservationSource.RECEIPT_OBSERVED, item.provenance, it.toBigDecimal()) }
    }.toMap()

    fun transactionBreakdown() = com.moneylens.app.ui.screens.transaction.ReceiptBreakdownUi(
        subtotalVnd?.toBigDecimal(), discountVnd?.toBigDecimal(), taxVnd?.toBigDecimal(), vatMode.name
    )
    fun recomputeWithEdits(
        editedItems: List<ReceiptLineItem> = lineItems,
        editedDiscountVnd: Long? = discountVnd,
        editedTaxVnd: Long? = taxVnd,
        editedTotalVnd: Long? = totalVnd,
        userConfirmedTotal: Boolean = false
    ): SmartReceiptResult {
        val recon = SmartReceiptEngine.reconcile(
            items = editedItems,
            printedSubtotal = subtotalVnd,
            discountVnd = editedDiscountVnd,
            taxVnd = editedTaxVnd,
            vatMode = vatMode,
            printedTotal = reconciliation.printedTotalVnd
        )
        return copy(
            lineItems = editedItems,
            discountVnd = editedDiscountVnd,
            taxVnd = editedTaxVnd,
            confirmedAmountVnd = if (userConfirmedTotal) editedTotalVnd else confirmedAmountVnd,
            reconciliation = recon
        )
    }
}

/**
 * SS-05A Smart Receipt Engine:
 * Multi-line item extraction, Vietnamese number parsing, item/receipt discount handling,
 * inclusive/exclusive VAT awareness, OCR truncated-digit suspicion detection, and
 * subtotal-vs-total financial reconciliation without double counting.
 */
object SmartReceiptEngine {

    private val vatInclusiveHints = listOf("DA BAO GOM VAT", "DA GOM VAT", "VAT INCLUDED", "INCL VAT", "BAO GOM THUE")
    private val vatExclusiveHints = listOf("CHUA BAO GOM VAT", "CHUA VAT", "EXCL VAT", "CONG THUE")

    private const val QUANTITY = "(?<![0-9.,])(\\d{1,3}(?:[.,]\\d{1,3})?)\\s*(kg|g|ml|l|hộp|chai|gói|cái|lon)?"
    private val QTY_UNIT_TOTAL_REGEX = Regex(
        "$QUANTITY\\s*[xX*]\\s*(\\d{1,3}(?:[.,]\\d{3})+|[0-9]{4,7})\\s+(\\d{1,3}(?:[.,]\\d{3})+|[0-9]{4,7})", RegexOption.IGNORE_CASE
    )
    private val QTY_UNIT_ONLY_REGEX = Regex(
        "^\\s*$QUANTITY\\s*[xX*]\\s*(\\d{1,3}(?:[.,]\\d{3})+|[0-9]{4,7})\\s*$", RegexOption.IGNORE_CASE
    )
    private val QTY_COLUMNS_REGEX = Regex(
        """(?:^|(?<=\s{2}))$QUANTITY\s{2,}(\d{1,3}(?:[.,]\d{3})+|\d{4,7})\s{2,}(\d{1,3}(?:[.,]\d{3})+|\d{4,7})$""",
        RegexOption.IGNORE_CASE
    )
    private val quantityColumnStart = Regex("""^\d{1,3}(?:[.,]\d{1,3})?\s{2,}""")
    private val TRUNCATED_VND_REGEX = Regex("\\b\\d{1,3}[.,]\\d{2}\\b(?!\\s*%)")

    fun parse(rawText: String): SmartReceiptResult {
        val base = ReceiptScanParser.parseSummary(rawText)
        val lines = rawText.trim().lines().map { it.trim() }.filter { it.isNotBlank() }

        val items = mutableListOf<ReceiptLineItem>()
        val suspectedTruncated = mutableListOf<String>()
        val uncertain = mutableListOf<UncertainReceiptLine>()
        val roles = lines.map(ReceiptScanParser::role)
        val lastHeader = roles.indexOfLast { it == Role.HEADER || it == Role.COLUMNS }
        val firstSummary = roles.indexOfFirst { it == Role.TOTAL || it == Role.SUBTOTAL || it == Role.PAYMENT }
        val headerEnd = if (firstSummary >= 0) lastHeader.coerceAtMost(firstSummary - 1) else lastHeader
        var pendingItemName: String? = null
        var pendingLineIdx: Int = -1
        var vatMode = VatMode.NONE

        val receiptSubtotal = base.subtotalAmount
        val receiptDiscount = base.discountAmount
        val receiptTax = base.taxAmount
        var pastItems = false
        var followsItem = false

        for (i in lines.indices) {
            if (!base.isReceipt) break
            val line = lines[i]
            val norm = ReceiptScanParser.normalizeAsciiUpper(line)
            val role = roles[i]
            if (role == Role.VAT) {
                vatMode = when {
                    vatExclusiveHints.any { norm.contains(it) } -> VatMode.EXCLUSIVE
                    vatInclusiveHints.any { norm.contains(it) } -> VatMode.INCLUSIVE
                    vatMode == VatMode.NONE && receiptTax != null -> VatMode.EXCLUSIVE
                    else -> vatMode
                }
            }

            val isColumnSubtotal = role == Role.SUBTOTAL && items.isEmpty() &&
                pendingItemName == null && ReceiptScanParser.summaryAmount(lines, i) == null
            val closesItems = role in setOf(Role.TOTAL, Role.SUBTOTAL, Role.PAYMENT, Role.DISCOUNT, Role.VAT) ||
                role == Role.FOOTER && (items.isNotEmpty() || uncertain.isNotEmpty())
            if (i > headerEnd && !isColumnSubtotal && closesItems) pastItems = true
            if (pastItems || role != Role.UNKNOWN || i <= headerEnd || i == 0 && line == base.merchant) {
                pendingItemName = null
                followsItem = false
                continue
            }

            if (TRUNCATED_VND_REGEX.containsMatchIn(line)) {
                suspectedTruncated.add(line)
                if (ReceiptScanParser.priceAtEnd.find(line) == null) {
                    uncertain.add(UncertainReceiptLine(i, line, null, "Số tiền OCR có thể thiếu chữ số"))
                    pendingItemName = null
                    followsItem = false
                    continue
                }
            }

            // Item-level discount right after an item (e.g., "-10.000" or "Giam mon -5.000")
            if ((line.startsWith("-") || norm.startsWith("GIAM MON ")) && followsItem) {
                val discVal = ReceiptScanParser.extractVietnamesePriceFromLine(line.removePrefix("-"))
                if (discVal != null && discVal > 0L) {
                    val last = items.removeAt(items.lastIndex)
                    items.add(last.copy(discountVnd = (last.discountVnd ?: 0L) + discVal))
                    pendingItemName = null
                    continue
                }
            }

            followsItem = false

            // Check multi-column qty x unit total on this line
            val qutMatch = QTY_UNIT_TOTAL_REGEX.find(line)?.takeIf { it.range.last == line.lastIndex }
                ?: QTY_COLUMNS_REGEX.find(line)
            if (qutMatch != null) {
                val qty = parseQuantity(qutMatch.groupValues[1])
                val unit = parseCleanNumber(qutMatch.groupValues[3])
                val total = parseCleanNumber(qutMatch.groupValues[4])
                val inlineName = line.substring(0, qutMatch.range.first).trim()
                val resolvedName = inlineName.ifBlank { pendingItemName.orEmpty() }
                if (!isItemName(resolvedName)) {
                    uncertain.add(UncertainReceiptLine(i, line, total, "Cột giá thiếu tên món"))
                    pendingItemName = null
                    continue
                }
                if (qty == null || unit == null || total == null || calculatedLinePrice(qty, unit) != total) {
                    uncertain.add(UncertainReceiptLine(i, line, total, "Số lượng × đơn giá khác thành tiền"))
                    pendingItemName = null
                    continue
                }
                items.add(
                    ReceiptLineItem(
                        lineIndex = if (inlineName.isBlank() && pendingLineIdx >= 0) pendingLineIdx else i,
                        name = cleanItemName(resolvedName),
                        quantity = qty?.toInt()?.coerceAtLeast(1) ?: 1,
                        observedQuantity = qty,
                        unit = qutMatch.groupValues[2].ifBlank { null },
                        unitPriceVnd = unit,
                        lineTotalVnd = total,
                        provenance = ReceiptFieldProvenance.OBSERVED,
                        rawLine = if (inlineName.isBlank() && pendingItemName != null) "$pendingItemName | $line" else line
                    )
                )
                pendingItemName = null
                followsItem = true
                continue
            }

            // Check qty x unit only line (paired with previous item name)
            val quOnly = QTY_UNIT_ONLY_REGEX.find(line)
            if (quOnly != null && pendingItemName != null) {
                val qty = parseQuantity(quOnly.groupValues[1])
                val unit = parseCleanNumber(quOnly.groupValues[3])
                items.add(
                    ReceiptLineItem(
                        lineIndex = pendingLineIdx,
                        name = cleanItemName(pendingItemName),
                        quantity = qty?.toInt()?.coerceAtLeast(1) ?: 1,
                        observedQuantity = qty,
                        unit = quOnly.groupValues[2].ifBlank { null },
                        unitPriceVnd = unit,
                        lineTotalVnd = calculatedLinePrice(qty, unit),
                        provenance = ReceiptFieldProvenance.DERIVED,
                        rawLine = "$pendingItemName | $line"
                    )
                )
                pendingItemName = null
                followsItem = true
                continue
            }

            val priceToken = ReceiptScanParser.priceAtEnd.find(line)
            val linePrice = priceToken?.value?.let(ReceiptScanParser::extractVietnamesePriceFromLine)
            val next = lines.getOrNull(i + 1)
            val followedByColumns = next != null && quantityColumnStart.containsMatchIn(next) &&
                ReceiptScanParser.priceAtEnd.find(next) != null
            if (priceToken != null && Role.COLUMNS in roles && followedByColumns &&
                priceToken.value.trim().all(Char::isDigit) && isItemName(line)
            ) {
                // Product codes or an OCR-distorted unit suffix can look like a bare price.
                // Keep the full description; the next row supplies the financial columns.
                pendingItemName = line
                pendingLineIdx = i
                continue
            }
            if (linePrice != null && linePrice > 0L) {
                val inlineName = line.take(priceToken.range.first).trim()
                val name = if (inlineName.isBlank()) {
                    // An isolated amount is only a continuation when a table anchors the item columns.
                    pendingItemName?.takeIf { Role.COLUMNS in roles }
                } else inlineName.takeIf(::isItemName)
                if (name != null) {
                    val quantity = extractLeadingOrTrailingQty(name)
                    items.add(
                        ReceiptLineItem(
                            lineIndex = if (inlineName.isBlank()) pendingLineIdx else i,
                            name = cleanItemName(name),
                            quantity = quantity ?: 1,
                            observedQuantity = quantity?.toBigDecimal(),
                            lineTotalVnd = linePrice,
                            rawLine = if (inlineName.isBlank()) "$name | $line" else line
                        )
                    )
                    followsItem = true
                } else {
                    uncertain.add(UncertainReceiptLine(i, line, linePrice, "Thiếu tên món hoặc chữ OCR không rõ"))
                }
                pendingItemName = null
            } else if (isItemName(line) && !TRUNCATED_VND_REGEX.containsMatchIn(line) && i > 0) {
                pendingItemName = line
                pendingLineIdx = i
            } else {
                pendingItemName = null
            }
        }

        val recon = reconcile(
            items = items,
            printedSubtotal = receiptSubtotal,
            discountVnd = receiptDiscount,
            taxVnd = receiptTax,
            vatMode = vatMode,
            printedTotal = base.totalAmount
        )

        val totalProv = when {
            base.conflictingTotals.isNotEmpty() -> ReceiptFieldProvenance.UNKNOWN
            base.totalAmount != null -> ReceiptFieldProvenance.OBSERVED
            else -> ReceiptFieldProvenance.UNKNOWN
        }

        val notes = base.evidenceNotes.toMutableList()
        notes.add(recon.statusMessageVi)
        if (suspectedTruncated.isNotEmpty()) {
            notes.add("Cảnh báo OCR: có số tiền nghi thiếu chữ số (${suspectedTruncated.first()}).")
        }

        return SmartReceiptResult(
            merchant = base.merchant,
            date = base.date,
            lineItems = items,
            subtotalVnd = receiptSubtotal,
            discountVnd = receiptDiscount,
            taxVnd = receiptTax,
            vatMode = vatMode,
            totalVnd = if (base.conflictingTotals.isEmpty()) base.totalAmount else null,
            totalProvenance = totalProv,
            conflictingTotals = base.conflictingTotals,
            reconciliation = recon,
            ocrSuspectedMissingDigits = suspectedTruncated,
            evidenceNotes = notes.distinct(),
            rawText = rawText,
            isReceipt = base.isReceipt,
            uncertainLines = uncertain,
            document = if (base.document == ReceiptDocument.CLEAR && items.isEmpty()) {
                ReceiptDocument.INCOMPLETE
            } else base.document
        )
    }

    fun reconcile(
        items: List<ReceiptLineItem>,
        printedSubtotal: Long?,
        discountVnd: Long?,
        taxVnd: Long?,
        vatMode: VatMode,
        printedTotal: Long?
    ): ReceiptReconciliationResult {
        val itemsSum = items.mapNotNull { it.netLineTotalVnd }.sum()
        val baseAmount = when {
            itemsSum > 0L -> itemsSum
            printedSubtotal != null && printedSubtotal > 0L -> printedSubtotal
            else -> null
        }

        val expected = baseAmount?.let { base ->
            val afterDiscount = (base - (discountVnd ?: 0L)).coerceAtLeast(0L)
            when (vatMode) {
                VatMode.INCLUSIVE -> afterDiscount // Already includes VAT; never double-count!
                else -> afterDiscount + (taxVnd ?: 0L)
            }
        }

        val discrepancy = if (expected != null && printedTotal != null) {
            abs(expected - printedTotal)
        } else null

        val reconciled = discrepancy == 0L && items.isNotEmpty()
        val statusMsg = when {
            expected == null && printedTotal == null -> "Chưa đủ dữ liệu đối soát tổng hóa đơn."
            expected != null && printedTotal == null ->
                "Tổng tính từ các dòng (${BasketDraft.formatVndPlain(expected)} đ) — thiếu dòng tổng in trên hóa đơn."
            reconciled ->
                "Đã đối soát khớp giữa chi tiết món và tổng thanh toán."
            discrepancy != null ->
                "Chênh lệch ${BasketDraft.formatVndPlain(discrepancy)} đ giữa tổng món (${BasketDraft.formatVndPlain(expected ?: 0L)} đ) và tổng hóa đơn (${BasketDraft.formatVndPlain(printedTotal ?: 0L)} đ)."
            else -> "Đã đọc tổng thanh toán trên hóa đơn."
        }

        return ReceiptReconciliationResult(
            itemsSumVnd = itemsSum,
            subtotalVnd = printedSubtotal,
            discountVnd = discountVnd,
            taxVnd = taxVnd,
            vatMode = vatMode,
            computedExpectedTotalVnd = expected,
            printedTotalVnd = printedTotal,
            discrepancyVnd = discrepancy,
            isReconciled = reconciled,
            statusMessageVi = statusMsg
        )
    }

    private fun parseCleanNumber(raw: String): Long? =
        raw.replace(".", "").replace(",", "").replace(" ", "").toLongOrNull()

    private fun cleanItemName(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ").trimEnd('-', ':', '.', ',')

    private fun isItemName(text: String) = ReceiptScanParser.possibleItemName(text)

    private fun parseQuantity(raw: String) = raw.replace(',', '.').toBigDecimalOrNull()?.takeIf { it.signum() > 0 }

    private fun calculatedLinePrice(quantity: BigDecimal?, unitPrice: Long?): Long? =
        if (quantity == null || unitPrice == null) null
        else quantity.multiply(unitPrice.toBigDecimal()).setScale(0, RoundingMode.HALF_UP).longValueExact()

    private fun extractLeadingOrTrailingQty(namePart: String): Int? {
        val lead = Regex("^(\\d{1,2})\\s*[xX*]\\s+").find(namePart)
        if (lead != null) return lead.groupValues[1].toIntOrNull()?.coerceIn(1, 99) ?: 1
        val trail = Regex("\\s+[xX*](\\d{1,2})$").find(namePart)
        if (trail != null) return trail.groupValues[1].toIntOrNull()?.coerceIn(1, 99) ?: 1
        return null
    }
}
